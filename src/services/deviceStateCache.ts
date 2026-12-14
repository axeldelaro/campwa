import { deriveBootstrapKeys, normalizePairingCode } from '../crypto/cryptoEngine';
import type {
  DataScreenTimeMsg,
  DataSystemStatusMsg,
  DeviceTelemetry,
  FamilyChatMessageItem,
  SharedLocationData,
} from '../types/sentinel';
import { publishRetainedRecord, readRetainedRecord } from './signalingService';

/**
 * #14: Zero-Wait (<150ms) Instant Dashboard Hydration Engine:
 * 1. Persists the latest per-device snapshot locally in browser storage so tapping a child card
 *    renders screen time, apps, battery, location and rules in <20ms with zero blank skeletons.
 * 2. Publishes & reads an end-to-end encrypted (AES-256-GCM derived from pairingCode) MQTT retained
 *    snapshot so opening the console from ANY device hydrates in ~150ms even while the phone sleeps.
 */
export interface CachedDeviceSnapshot {
  telemetry: DeviceTelemetry | null;
  screenTime: DataScreenTimeMsg | null;
  systemStatus: DataSystemStatusMsg | null;
  locationData: SharedLocationData | null;
  familyChat?: FamilyChatMessageItem[];
  savedAt: number;
}

interface RetainedSnapshotCipher {
  v: 1;
  iv: string;
  ct: string;
}

const LOCAL_CACHE_PREFIX = 'adminhub_zerowait_v59_';
const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder();

function u8ToB64(bytes: Uint8Array): string {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin);
}

function b64ToU8(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

function cacheKey(code: string): string {
  return `${LOCAL_CACHE_PREFIX}${normalizePairingCode(code)}`;
}

function retainedTopicFor(topicId: string): string {
  return `scam/v6/snap/${topicId}`;
}

export function clearAllLocalDeviceSnapshots(): void {
  try {
    const toRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (
        k &&
        (k.startsWith(LOCAL_CACHE_PREFIX) ||
          k.startsWith('sentinelcam.offline.queue') ||
          k.startsWith('adminhub_zerowait_'))
      ) {
        toRemove.push(k);
      }
    }
    for (const k of toRemove) {
      localStorage.removeItem(k);
    }
  } catch {
    // Ignore storage errors
  }
}

export function loadLocalDeviceSnapshot(code: string): CachedDeviceSnapshot | null {
  const clean = normalizePairingCode(code);
  if (clean.length !== 6) return null;
  try {
    const raw = localStorage.getItem(cacheKey(clean));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as CachedDeviceSnapshot;
    if (!parsed || typeof parsed !== 'object') return null;
    return parsed;
  } catch {
    return null;
  }
}

export function saveLocalDeviceSnapshot(
  code: string,
  patch: Partial<CachedDeviceSnapshot>
): CachedDeviceSnapshot | null {
  const clean = normalizePairingCode(code);
  if (clean.length !== 6) return null;
  const prev = loadLocalDeviceSnapshot(clean) ?? {
    telemetry: null,
    screenTime: null,
    systemStatus: null,
    locationData: null,
    familyChat: [],
    savedAt: 0,
  };

  // Strip heavy base64 thumbnails/photos before persisting to localStorage / retained MQTT
  const liteScreenTime = patch.screenTime
    ? {
        ...patch.screenTime,
        securityEvents: (patch.screenTime.securityEvents ?? []).slice(0, 15).map((ev) => ({
          ...ev,
          photoBase64: undefined,
        })),
      }
    : prev.screenTime;

  const next: CachedDeviceSnapshot = {
    telemetry: patch.telemetry !== undefined ? patch.telemetry : prev.telemetry,
    screenTime: liteScreenTime,
    systemStatus: patch.systemStatus !== undefined ? patch.systemStatus : prev.systemStatus,
    locationData: patch.locationData !== undefined ? patch.locationData : prev.locationData,
    familyChat:
      patch.familyChat !== undefined ? patch.familyChat.slice(-40) : (prev.familyChat ?? []),
    savedAt: Date.now(),
  };

  try {
    localStorage.setItem(cacheKey(clean), JSON.stringify(next));
  } catch {
    // Ignore storage quota errors
  }
  return next;
}

export async function publishEncryptedRetainedSnapshot(
  code: string,
  snapshot: CachedDeviceSnapshot
): Promise<void> {
  const clean = normalizePairingCode(code);
  if (clean.length !== 6) return;
  try {
    const keys = await deriveBootstrapKeys(clean);
    const compact: CachedDeviceSnapshot = {
      ...snapshot,
      screenTime: snapshot.screenTime
        ? {
            ...snapshot.screenTime,
            apps: (snapshot.screenTime.apps ?? []).slice(0, 45),
            recentDnsLogs: (snapshot.screenTime.recentDnsLogs ?? []).slice(0, 10),
          }
        : null,
      familyChat: (snapshot.familyChat ?? []).slice(-20),
    };
    const iv = new Uint8Array(12);
    crypto.getRandomValues(iv);
    const aad = textEncoder.encode(`snap-v59:${keys.topicId}`);
    const ctBuf = await crypto.subtle.encrypt(
      { name: 'AES-GCM', iv, additionalData: aad as BufferSource, tagLength: 128 },
      keys.bootstrapEncKey,
      textEncoder.encode(JSON.stringify(compact))
    );
    const cipher: RetainedSnapshotCipher = {
      v: 1,
      iv: u8ToB64(iv),
      ct: u8ToB64(new Uint8Array(ctBuf)),
    };
    await publishRetainedRecord(retainedTopicFor(keys.topicId), JSON.stringify(cipher));
  } catch {
    // Best-effort serverless replication
  }
}

export async function readEncryptedRetainedSnapshot(
  code: string
): Promise<CachedDeviceSnapshot | null> {
  const clean = normalizePairingCode(code);
  if (clean.length !== 6) return null;
  try {
    const keys = await deriveBootstrapKeys(clean);
    const records = await readRetainedRecord(retainedTopicFor(keys.topicId), 1400);
    const aad = textEncoder.encode(`snap-v59:${keys.topicId}`);
    let newest: CachedDeviceSnapshot | null = null;
    for (const raw of records) {
      try {
        const cipher = JSON.parse(raw) as RetainedSnapshotCipher;
        if (!cipher || cipher.v !== 1 || !cipher.iv || !cipher.ct) continue;
        const ptBuf = await crypto.subtle.decrypt(
          {
            name: 'AES-GCM',
            iv: b64ToU8(cipher.iv) as BufferSource,
            additionalData: aad as BufferSource,
            tagLength: 128,
          },
          keys.bootstrapEncKey,
          b64ToU8(cipher.ct) as BufferSource
        );
        const dec = JSON.parse(textDecoder.decode(ptBuf)) as CachedDeviceSnapshot;
        if (dec && typeof dec.savedAt === 'number') {
          if (!newest || dec.savedAt > newest.savedAt) {
            newest = dec;
          }
        }
      } catch {
        // Ignore invalid record
      }
    }
    if (newest) {
      saveLocalDeviceSnapshot(clean, newest);
    }
    return newest;
  } catch {
    return null;
  }
}
