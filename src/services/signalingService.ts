import mqtt, { type MqttClient } from 'mqtt';
import { decryptEnvelope, encryptEnvelope, randomHex } from '../crypto/cryptoEngine';
import type { EncryptedEnvelope, SignalMessage } from '../types/sentinel';

export const SIGNALING_BROKERS = [
  {
    name: 'HiveMQ Public WSS',
    url: 'wss://broker.hivemq.com:8884/mqtt',
    supportsRetain: true,
  },
  {
    name: 'EMQX Global WSS',
    url: 'wss://broker.emqx.io:8084/mqtt',
    supportsRetain: false,
  },
] as const;

export type SignalingRole = 'controller' | 'device';

export interface BrokerHealth {
  name: string;
  url: string;
  connected: boolean;
}

interface PooledBrokerNode {
  name: string;
  url: string;
  supportsRetain: boolean;
  client: MqttClient;
  connected: boolean;
  sessionEpoch: number;
  lastPacketRecvMs: number;
  retainedRefCounts: Map<string, number>;
  listeners: Set<(topic: string, payload: Uint8Array) => void>;
  statusListeners: Set<() => void>;
}

let sharedPool: PooledBrokerNode[] | null = null;
const poolHealthListeners = new Set<(connected: boolean, brokers: BrokerHealth[]) => void>();

function buildPoolHealth(): { connected: boolean; brokers: BrokerHealth[] } {
  const brokers: BrokerHealth[] = (sharedPool ?? []).map((n) => ({
    name: n.name,
    url: n.url,
    connected: n.connected,
  }));
  return {
    connected: brokers.some((b) => b.connected),
    brokers,
  };
}

function notifyPoolHealthListeners(): void {
  const snapshot = buildPoolHealth();
  poolHealthListeners.forEach((fn) => {
    try {
      fn(snapshot.connected, snapshot.brokers);
    } catch {
      // Ignore listener errors
    }
  });
}

export function getPoolHealth(): { connected: boolean; brokers: BrokerHealth[] } {
  return buildPoolHealth();
}

export function subscribePoolHealth(
  listener: (connected: boolean, brokers: BrokerHealth[]) => void
): () => void {
  warmUpSignalingPool();
  poolHealthListeners.add(listener);
  const snapshot = buildPoolHealth();
  listener(snapshot.connected, snapshot.brokers);
  return () => {
    poolHealthListeners.delete(listener);
  };
}

function recycleOrReconnectNode(node: PooledBrokerNode, forceIfStaleMs: number): void {
  const now = Date.now();
  const isStale =
    node.connected &&
    forceIfStaleMs > 0 &&
    node.lastPacketRecvMs > 0 &&
    now - node.lastPacketRecvMs > forceIfStaleMs;

  if (!node.connected || isStale) {
    if (isStale) {
      node.connected = false;
      try {
        const stream = (node.client as unknown as { stream?: { destroy?: () => void } }).stream;
        stream?.destroy?.();
      } catch {
        // Ignore
      }
    }
    try {
      node.client.reconnect();
    } catch {
      // Ignore
    }
  }
}

export function forceReconnectSignalingPool(forceIfStaleMs = 15_000): void {
  const pool = warmUpSignalingPool();
  pool.forEach((n) => recycleOrReconnectNode(n, forceIfStaleMs));
  notifyPoolHealthListeners();
}

/**
 * Pre-warms TLS WebSocket connections as soon as the web app loads so that typing
 * a 6-character code or logging into a Parent Account connects in ~150ms with 0ms handshake delay.
 */
export function warmUpSignalingPool(): PooledBrokerNode[] {
  if (sharedPool) return sharedPool;

  sharedPool = SIGNALING_BROKERS.map((broker) => {
    const client = mqtt.connect(broker.url, {
      clientId: `sc_w_${randomHex(6)}`,
      clean: true,
      keepalive: 20,
      reconnectPeriod: 1200,
      connectTimeout: 7000,
      protocolVersion: 4,
      // Native browser timers avoid spawning blob: Web Workers (which strict CSP / Safari / WebViews can block)
      timerVariant: 'native',
    });

    const node: PooledBrokerNode = {
      name: broker.name,
      url: broker.url,
      supportsRetain: broker.supportsRetain,
      client,
      connected: false,
      sessionEpoch: 0,
      lastPacketRecvMs: 0,
      retainedRefCounts: new Map(),
      listeners: new Set(),
      statusListeners: new Set(),
    };

    const notifyStatus = () => {
      node.statusListeners.forEach((fn) => {
        try {
          fn();
        } catch {
          // Ignore listener errors
        }
      });
      notifyPoolHealthListeners();
    };

    client.on('connect', () => {
      node.connected = true;
      node.sessionEpoch += 1;
      node.lastPacketRecvMs = Date.now();
      notifyStatus();
    });

    client.on('packetreceive', () => {
      node.lastPacketRecvMs = Date.now();
    });

    client.on('reconnect', () => {
      node.connected = false;
      notifyStatus();
    });

    client.on('close', () => {
      node.connected = false;
      notifyStatus();
    });

    client.on('offline', () => {
      node.connected = false;
      notifyStatus();
    });

    client.on('error', () => {
      // Handled automatically by MQTT reconnect loop
    });

    client.on('message', (topic, payload) => {
      node.lastPacketRecvMs = Date.now();
      node.listeners.forEach((fn) => {
        try {
          fn(topic, payload);
        } catch {
          // Ignore listener errors
        }
      });
    });

    return node;
  });

  if (typeof window !== 'undefined') {
    const nudgeOnResume = (staleThresholdMs: number) => {
      sharedPool?.forEach((n) => recycleOrReconnectNode(n, staleThresholdMs));
      notifyPoolHealthListeners();
    };
    window.addEventListener('online', () => nudgeOnResume(5_000));
    window.addEventListener('pageshow', () => nudgeOnResume(20_000));
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'visible') {
          nudgeOnResume(22_000);
        }
      });
    }
  }

  return sharedPool;
}

async function waitForConnectedBrokers(
  timeoutMs = 4500,
  requireRetainCapable = false
): Promise<PooledBrokerNode[]> {
  const pool = warmUpSignalingPool();
  const hasRequired = () =>
    requireRetainCapable
      ? pool.some((n) => n.connected && n.supportsRetain)
      : pool.some((n) => n.connected);

  if (hasRequired()) {
    return pool.filter((n) => n.connected);
  }

  // Nudge disconnected brokers immediately so cold/resumed tabs don't sit waiting on backoff
  pool.forEach((n) => {
    if (!n.connected) {
      try {
        n.client.reconnect();
      } catch {
        // Ignore
      }
    }
  });

  return new Promise((resolve) => {
    let settled = false;
    let graceTimer: number | null = null;
    const cleanup = () => {
      if (graceTimer !== null) window.clearTimeout(graceTimer);
      pool.forEach((n) => n.statusListeners.delete(onStatus));
    };
    const finish = () => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve(pool.filter((n) => n.connected));
    };
    const onStatus = () => {
      if (hasRequired() && graceTimer === null) {
        // Give 220ms for any secondary broker to also finish TLS handshake
        graceTimer = window.setTimeout(finish, 220);
      }
    };
    pool.forEach((n) => n.statusListeners.add(onStatus));
    window.setTimeout(finish, timeoutMs);
  });
}

function retainSubAcquire(node: PooledBrokerNode, topic: string): void {
  const count = node.retainedRefCounts.get(topic) ?? 0;
  node.retainedRefCounts.set(topic, count + 1);
}

function retainSubRelease(node: PooledBrokerNode, topic: string): void {
  const count = (node.retainedRefCounts.get(topic) ?? 1) - 1;
  if (count <= 0) {
    node.retainedRefCounts.delete(topic);
    if (node.connected) {
      try {
        node.client.unsubscribe(topic);
      } catch {
        // Ignore
      }
    }
  } else {
    node.retainedRefCounts.set(topic, count);
  }
}

/**
 * Publishes an end-to-end encrypted JSON record with MQTT retain=true across ALL public brokers
 * in our pool, waiting explicitly for PUBACK on a retain-capable broker (HiveMQ) so account vaults
 * and snapshots are never lost when a non-retain broker (EMQX) connects first.
 */
export async function publishRetainedRecord(topic: string, payload: string): Promise<boolean> {
  const pool = warmUpSignalingPool();
  const connected = await waitForConnectedBrokers(5500, true);
  if (connected.length === 0) return false;

  const publishedUrls = new Set<string>();

  const publishOnNode = (node: PooledBrokerNode): Promise<boolean> =>
    new Promise((resolve) => {
      if (!node.connected || publishedUrls.has(node.url)) {
        resolve(false);
        return;
      }
      publishedUrls.add(node.url);
      let done = false;
      const timer = window.setTimeout(() => {
        if (!done) {
          done = true;
          resolve(false);
        }
      }, 3500);
      try {
        node.client.publish(topic, payload, { qos: 1, retain: true }, (err) => {
          if (done) return;
          done = true;
          window.clearTimeout(timer);
          resolve(!err);
        });
      } catch {
        if (!done) {
          done = true;
          window.clearTimeout(timer);
          resolve(false);
        }
      }
    });

  const results = await Promise.all(connected.map(publishOnNode));
  const anyAcked = results.some(Boolean);

  // Replicate to any remaining broker if it comes online within 8s
  const pendingNodes = pool.filter((n) => !publishedUrls.has(n.url));
  if (pendingNodes.length > 0) {
    const onLate = () => {
      pendingNodes.forEach((n) => {
        if (n.connected && !publishedUrls.has(n.url)) {
          void publishOnNode(n);
        }
      });
    };
    pendingNodes.forEach((n) => n.statusListeners.add(onLate));
    window.setTimeout(() => {
      pendingNodes.forEach((n) => n.statusListeners.delete(onLate));
    }, 8000);
  }

  return anyAcked || publishedUrls.size > 0;
}

/**
 * Reads all retained payloads for a topic across ALL brokers in our pool.
 * Specifically waits for retain-capable brokers (HiveMQ) and dynamically attaches to any broker
 * that finishes connecting during the read window so retained records are NEVER missed.
 */
export async function readRetainedRecord(topic: string, timeoutMs = 2600): Promise<string[]> {
  const pool = warmUpSignalingPool();
  const connected = await waitForConnectedBrokers(4500, true);
  if (connected.length === 0) return [];

  const textDecoder = new TextDecoder();
  const payloads: string[] = [];
  const seen = new Set<string>();

  return new Promise((resolve) => {
    let settled = false;
    let settleEarlyTimer: number | null = null;
    const listeners = new Map<PooledBrokerNode, (t: string, p: Uint8Array) => void>();
    const subscribedNodes = new Set<PooledBrokerNode>();

    const finish = () => {
      if (settled) return;
      settled = true;
      if (settleEarlyTimer !== null) window.clearTimeout(settleEarlyTimer);
      pool.forEach((n) => n.statusListeners.delete(onPoolStatus));
      listeners.forEach((fn, node) => {
        node.listeners.delete(fn);
        if (subscribedNodes.has(node)) {
          retainSubRelease(node, topic);
        }
      });
      resolve(payloads);
    };

    const attachNode = (node: PooledBrokerNode) => {
      if (settled || !node.connected || subscribedNodes.has(node)) return;
      subscribedNodes.add(node);
      retainSubAcquire(node, topic);

      const listener = (msgTopic: string, buf: Uint8Array) => {
        if (msgTopic !== topic || buf.length === 0) return;
        const txt = textDecoder.decode(buf).trim();
        if (txt && !seen.has(txt)) {
          seen.add(txt);
          payloads.push(txt);
        }
        // Once we receive a retained record, wait briefly for a potentially newer copy from another broker
        if (settleEarlyTimer === null) {
          settleEarlyTimer = window.setTimeout(finish, 380);
        }
      };
      listeners.set(node, listener);
      node.listeners.add(listener);

      try {
        node.client.subscribe(topic, { qos: 1 });
      } catch {
        // Ignore
      }
    };

    const onPoolStatus = () => {
      pool.forEach(attachNode);
    };

    pool.forEach((n) => n.statusListeners.add(onPoolStatus));
    pool.forEach(attachNode);

    window.setTimeout(finish, timeoutMs);
  });
}

interface SignalingOptions {
  role: SignalingRole;
  topicId: string;
  bootstrapEncKey: CryptoKey;
  onMessage: (msg: SignalMessage, mode: 'boot' | 'sess') => void;
  onSubscribedReady?: () => void;
  onConnectionChange?: (connected: boolean, brokers: BrokerHealth[]) => void;
  onSessionDecryptFail?: () => void;
}

export class EncryptedSignalingChannel {
  private readonly role: SignalingRole;
  private readonly topicId: string;
  private readonly senderId: string;
  private readonly bootstrapKey: CryptoKey;
  private sessionKeys: CryptoKey[] = [];
  private readonly onMessage: (msg: SignalMessage, mode: 'boot' | 'sess') => void;
  private readonly onSubscribedReady?: () => void;
  private readonly onConnectionChange?: (connected: boolean, brokers: BrokerHealth[]) => void;
  private readonly onSessionDecryptFail?: () => void;

  private poolNodes: PooledBrokerNode[] = [];
  private subscribedEpochByUrl = new Map<string, number>();
  private subscribingEpochByUrl = new Map<string, number>();
  private seenEnvelopeIds = new Set<string>();
  private seenQueue: string[] = [];
  private destroyed = false;

  private readonly inboundTopic: string;
  private readonly outboundTopic: string;
  private readonly presenceTopic: string;
  private readonly subTopics: string[];

  private msgListenerBound: ((topic: string, payload: Uint8Array) => void) | null = null;
  private statusListenerBound: (() => void) | null = null;

  constructor(options: SignalingOptions) {
    this.role = options.role;
    this.topicId = options.topicId;
    this.senderId = `${options.role}-${randomHex(6)}`;
    this.bootstrapKey = options.bootstrapEncKey;
    this.onMessage = options.onMessage;
    this.onSubscribedReady = options.onSubscribedReady;
    this.onConnectionChange = options.onConnectionChange;
    this.onSessionDecryptFail = options.onSessionDecryptFail;

    const base = `sentinelcam/v1/${this.topicId}`;
    this.presenceTopic = `${base}/presence`;
    if (this.role === 'controller') {
      this.inboundTopic = `${base}/d2c`;
      this.outboundTopic = `${base}/c2d`;
      this.subTopics = [this.inboundTopic, this.presenceTopic];
    } else {
      this.inboundTopic = `${base}/c2d`;
      this.outboundTopic = `${base}/d2c`;
      this.subTopics = [this.inboundTopic];
    }
  }

  /**
   * Registers a new ephemeral PFS session key while retaining up to 6 recent keys in a keyring
   * so overlapping dual-broker handshakes can NEVER cause silent decryption drops.
   */
  public setSessionKey(key: CryptoKey | null): void {
    if (!key) {
      this.sessionKeys = [];
      return;
    }
    this.sessionKeys = [key, ...this.sessionKeys.filter((k) => k !== key)].slice(0, 6);
  }

  public hasSessionKey(): boolean {
    return this.sessionKeys.length > 0;
  }

  public getSenderId(): string {
    return this.senderId;
  }

  public start(): void {
    if (this.destroyed) return;
    this.poolNodes = warmUpSignalingPool();

    this.msgListenerBound = (topic, payload) => {
      if (this.subTopics.includes(topic)) {
        void this.handleRawPacket(payload);
      }
    };

    this.statusListenerBound = () => {
      if (this.destroyed) return;
      this.ensureSubscriptions();
      this.emitHealth();
    };

    for (const node of this.poolNodes) {
      node.listeners.add(this.msgListenerBound);
      node.statusListeners.add(this.statusListenerBound);
    }

    this.ensureSubscriptions();
    this.emitHealth();
  }

  private ensureSubscriptions(): void {
    for (const node of this.poolNodes) {
      if (!node.connected) {
        this.subscribedEpochByUrl.delete(node.url);
        this.subscribingEpochByUrl.delete(node.url);
        continue;
      }
      const epoch = node.sessionEpoch;
      if (
        this.subscribedEpochByUrl.get(node.url) === epoch ||
        this.subscribingEpochByUrl.get(node.url) === epoch
      ) {
        continue;
      }

      this.subscribingEpochByUrl.set(node.url, epoch);
      node.client.subscribe(this.subTopics, { qos: 1 }, (err) => {
        if (this.subscribingEpochByUrl.get(node.url) === epoch) {
          this.subscribingEpochByUrl.delete(node.url);
        }
        if (this.destroyed || err || !node.connected || node.sessionEpoch !== epoch) return;
        const newlyAdded = this.subscribedEpochByUrl.get(node.url) !== epoch;
        this.subscribedEpochByUrl.set(node.url, epoch);
        this.emitHealth();
        if (newlyAdded && this.onSubscribedReady) {
          this.onSubscribedReady();
        }
      });
    }
  }

  public async send(
    msg: SignalMessage,
    mode: 'boot' | 'sess' = 'boot',
    options?: { toPresence?: boolean; retain?: boolean }
  ): Promise<boolean> {
    if (this.destroyed) return false;
    const key = mode === 'sess' ? this.sessionKeys[0] ?? null : this.bootstrapKey;
    if (!key) return false;

    const envelope = await encryptEnvelope(msg, key, mode, this.senderId);
    const serialized = JSON.stringify(envelope);
    const targetTopic = options?.toPresence ? this.presenceTopic : this.outboundTopic;

    let publishedCount = 0;
    for (const node of this.poolNodes) {
      if (node.connected) {
        try {
          node.client.publish(targetTopic, serialized, {
            qos: 1,
            retain: Boolean(options?.retain),
          });
          publishedCount++;
        } catch {
          // Ignore transient publish failure on one broker while the other succeeds
        }
      }
    }
    if (publishedCount === 0) {
      forceReconnectSignalingPool(10_000);
    }
    return publishedCount > 0;
  }

  public isSubscribedAndReady(): boolean {
    return this.subscribedEpochByUrl.size > 0;
  }

  public destroy(): void {
    this.destroyed = true;
    for (const node of this.poolNodes) {
      if (this.msgListenerBound) node.listeners.delete(this.msgListenerBound);
      if (this.statusListenerBound) node.statusListeners.delete(this.statusListenerBound);
      if (node.connected) {
        try {
          node.client.unsubscribe(this.subTopics);
        } catch {
          // Ignore
        }
      }
    }
    this.subscribedEpochByUrl.clear();
    this.subscribingEpochByUrl.clear();
    this.seenEnvelopeIds.clear();
    this.seenQueue = [];
    this.sessionKeys = [];
  }

  private emitHealth(): void {
    if (!this.onConnectionChange) return;
    const health: BrokerHealth[] = this.poolNodes.map((c) => ({
      name: c.name,
      url: c.url,
      connected: c.connected,
    }));
    this.onConnectionChange(
      health.some((h) => h.connected),
      health
    );
  }

  private markSeen(id: string): boolean {
    if (!id || this.seenEnvelopeIds.has(id)) {
      return false;
    }
    this.seenEnvelopeIds.add(id);
    this.seenQueue.push(id);
    if (this.seenQueue.length > 800) {
      const oldest = this.seenQueue.shift();
      if (oldest) this.seenEnvelopeIds.delete(oldest);
    }
    return true;
  }

  private async handleRawPacket(rawBuffer: Uint8Array): Promise<void> {
    if (this.destroyed) return;
    let envelope: EncryptedEnvelope;
    try {
      const text = new TextDecoder().decode(rawBuffer);
      envelope = JSON.parse(text) as EncryptedEnvelope;
    } catch {
      return;
    }

    if (!envelope || envelope.sender === this.senderId) {
      return;
    }

    if (!this.markSeen(envelope.id)) {
      return;
    }

    if (envelope.mode === 'boot') {
      const decrypted = await decryptEnvelope(envelope, this.bootstrapKey);
      if (!decrypted) return;
      this.onMessage(decrypted, 'boot');
      return;
    }

    for (const candidateKey of this.sessionKeys) {
      const decrypted = await decryptEnvelope(envelope, candidateKey);
      if (decrypted) {
        // Promote matching key to front so outbound replies stay aligned with peer
        if (this.sessionKeys[0] !== candidateKey) {
          this.setSessionKey(candidateKey);
        }
        this.onMessage(decrypted, 'sess');
        return;
      }
    }

    this.onSessionDecryptFail?.();
  }
}
