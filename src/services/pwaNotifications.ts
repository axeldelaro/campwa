/**
 * #18: Native PWA System Notifications & App Icon Badge Engine:
 * - Triggers OS-level notifications via ServiceWorkerRegistration.showNotification()
 *   whenever a priority SOS, +15m time request, geofence alert, or security intrusion arrives.
 * - Updates navigator.setAppBadge(count) on installed mobile/desktop PWAs.
 */

const PREF_KEY = 'adminhub_pwa_notifs_v59';

export function isPwaNotificationsSupported(): boolean {
  return typeof window !== 'undefined' && 'Notification' in window;
}

export function loadPwaNotificationsEnabled(): boolean {
  if (!isPwaNotificationsSupported()) return false;
  try {
    return (
      localStorage.getItem(PREF_KEY) === '1' && Notification.permission === 'granted'
    );
  } catch {
    return false;
  }
}

export async function togglePwaNotifications(enable: boolean): Promise<{
  enabled: boolean;
  error?: string;
}> {
  if (!isPwaNotificationsSupported()) {
    return { enabled: false, error: 'Notifications non supportées par ce navigateur.' };
  }
  if (!enable) {
    try {
      localStorage.setItem(PREF_KEY, '0');
    } catch {
      // Ignore
    }
    updatePwaAppBadge(0);
    return { enabled: false };
  }

  let perm = Notification.permission;
  if (perm === 'default') {
    try {
      perm = await Notification.requestPermission();
    } catch {
      perm = 'denied';
    }
  }
  if (perm !== 'granted') {
    return {
      enabled: false,
      error: 'Autorisez les notifications pour ce site dans les réglages du navigateur.',
    };
  }
  try {
    localStorage.setItem(PREF_KEY, '1');
  } catch {
    // Ignore
  }
  return { enabled: true };
}

export function updatePwaAppBadge(count: number): void {
  if (typeof navigator === 'undefined') return;
  const nav = navigator as Navigator & {
    setAppBadge?: (contents?: number) => Promise<void>;
    clearAppBadge?: () => Promise<void>;
  };
  try {
    if (count > 0 && typeof nav.setAppBadge === 'function') {
      void nav.setAppBadge(count).catch(() => {});
    } else if (count <= 0 && typeof nav.clearAppBadge === 'function') {
      void nav.clearAppBadge().catch(() => {});
    }
  } catch {
    // Ignore unsupported badge API
  }
}

export async function firePwaSystemNotification(opts: {
  title: string;
  body: string;
  tag: string;
  urgent?: boolean;
}): Promise<void> {
  if (!loadPwaNotificationsEnabled()) return;
  try {
    if ('serviceWorker' in navigator) {
      const reg = await navigator.serviceWorker.getRegistration();
      if (reg && typeof reg.showNotification === 'function') {
        await reg.showNotification(opts.title, {
          body: opts.body,
          tag: opts.tag,
          icon: './icon.svg',
          badge: './icon.svg',
          requireInteraction: Boolean(opts.urgent),
        });
        return;
      }
    }
    new Notification(opts.title, {
      body: opts.body,
      tag: opts.tag,
      icon: './icon.svg',
    });
  } catch {
    // Ignore transient notification error
  }
}
