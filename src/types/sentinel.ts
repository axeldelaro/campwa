export type PortalOperationalState = 'offline' | 'standby' | 'connecting' | 'streaming' | 'locked';

export type CameraFacingMode = 'front' | 'back';

export type MediaSourceMode = 'camera' | 'screen' | 'intercom';

export type StreamQualityPreset = 'sd' | 'hd';

export type AccessProfileRole = 'owner' | 'friend' | 'guest';

export type GpsTrackingMode = 'eco' | 'balanced' | 'precision';

export type GpsTrackerState =
  | 'disabled'
  | 'no_permission'
  | 'moving'
  | 'stationary'
  | 'battery_saver';

export interface GlobalShareSettings {
  allowScreenShare: boolean;
  allowContacts: boolean;
  allowLocation: boolean;
  allowLocationHistory: boolean;
  gpsTrackingMode: GpsTrackingMode;
  allowDeviceInfo: boolean;
  allowIntercom: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
  allowGallery?: boolean;
  screenShareReady: boolean;
}

export interface AccessProfile {
  id: string;
  name: string;
  role: 'friend' | 'guest';
  code: string;
  enabled: boolean;
  createdAt: number;
  expiresAt: number | null;
  allowAudio: boolean;
  allowSwitchCamera: boolean;
  allowScreenShare: boolean;
  allowContacts: boolean;
  allowLocation: boolean;
  allowDeviceInfo: boolean;
  allowIntercom: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
  lastAccessAt: number | null;
}

export interface AccessProfileInput {
  id?: string;
  name: string;
  role: 'friend' | 'guest';
  code: string;
  enabled: boolean;
  expiresAt: number | null;
  allowAudio: boolean;
  allowSwitchCamera: boolean;
  allowScreenShare: boolean;
  allowContacts: boolean;
  allowLocation: boolean;
  allowDeviceInfo: boolean;
  allowIntercom: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
}

export interface SharedContactItem {
  id: string;
  name: string;
  phones: string[];
  emails: string[];
}

export interface SharedLocationData {
  latitude: number;
  longitude: number;
  accuracyMeters: number;
  speedKmh?: number;
  bearing?: number;
  altitude?: number;
  batteryLevel?: number;
  dwellSeconds?: number;
  provider: string;
  timestamp: number;
}

export interface GpsTrackPoint {
  timestamp: number;
  latitude: number;
  longitude: number;
  accuracyMeters: number;
  speedKmh: number;
  batteryLevel: number;
  dwellSeconds: number;
  provider: string;
}

export interface LocationHistoryBundle {
  points: GpsTrackPoint[];
  rawPointCount: number;
  totalDistanceMeters: number;
  maxSpeedKmh: number;
  stopsCount: number;
  trackerState: GpsTrackerState;
  trackingMode: GpsTrackingMode;
  error?: string;
}

export interface SharedDeviceInfoData {
  deviceName: string;
  manufacturer: string;
  model: string;
  androidVersion: string;
  sdkInt: number;
  batteryLevel: number;
  isCharging: boolean;
  networkType: string;
  storageFreeMb: number;
  storageTotalMb: number;
  uptimeSec: number;
  timestamp: number;
}

export interface EncryptedEnvelope {
  v: 1;
  aad?: 1;
  id: string;
  mode: 'boot' | 'sess';
  sender: string;
  ts: number;
  iv: string;
  ct: string;
}

export interface DerivedBootstrapKeys {
  normalizedCode: string;
  topicId: string;
  wakePushTopic: string;
  bootstrapEncKey: CryptoKey;
  bootstrapEncRaw: Uint8Array;
  bootstrapAuthRaw: Uint8Array;
}

export interface PairedDeviceRecord {
  pairingCode: string;
  deviceId: string;
  deviceName: string;
  childName?: string;
  tokenId: string;
  sasCode: string;
  sasSymbols: string;
  accessRole?: AccessProfileRole;
  accessName?: string;
  pairedAt: number;
  lastConnectedAt: number;
}

export interface ActiveAccessGrant {
  role: AccessProfileRole;
  name: string;
  expiresAt: number | null;
  allowAudio: boolean;
  allowSwitchCamera: boolean;
  allowScreenShare: boolean;
  allowContacts: boolean;
  allowLocation: boolean;
  allowDeviceInfo: boolean;
  allowIntercom: boolean;
  allowSmsRelay: boolean;
  allowDeviceControl: boolean;
}

export interface DevicePermissionsHealth {
  camera: boolean;
  microphone: boolean;
  location: boolean;
  backgroundLocation: boolean;
  contacts: boolean;
  readSms: boolean;
  sendSms: boolean;
  callLog?: boolean;
  callScreening?: boolean;
  notificationListener?: boolean;
  writeSettings?: boolean;
  gallery: boolean;
  storageManage: boolean;
  usageAccess: boolean;
  overlay: boolean;
  accessibilityService?: boolean;
  batteryUnrestricted: boolean;
  deviceAdmin: boolean;
  manufacturer?: string;
}

export interface DeviceTelemetry {
  deviceId: string;
  deviceName: string;
  portalState: 'standby' | 'streaming' | 'locked';
  paired: boolean;
  pairedTokenId: string | null;
  lockoutRemainingMs: number;
  failedAttempts: number;
  batteryLevel: number;
  isCharging: boolean;
  batteryTempC?: number;
  networkType: string;
  cameraFacing: CameraFacingMode;
  mediaMode?: MediaSourceMode;
  micEnabled: boolean;
  intercomActive?: boolean;
  torchEnabled?: boolean;
  ringingActive?: boolean;
  uptimeSec: number;
  accessRole?: AccessProfileRole;
  accessName?: string;
  accessExpiresAt?: number | null;
  allowAudio?: boolean;
  allowSwitchCamera?: boolean;
  allowScreenShare?: boolean;
  allowContacts?: boolean;
  allowLocation?: boolean;
  allowDeviceInfo?: boolean;
  allowIntercom?: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
  activeAppLocksCount?: number;
  screenPausedUntilMs?: number;
  adminProtectionEnabled?: boolean;
  hasAdminPin?: boolean;
  deviceAdminActive?: boolean;
  lostModeEnabled?: boolean;
  curfewEnabled?: boolean;
  schoolModeUntilMs?: number;
  blockSettingsAndStore?: boolean;
  pendingRequestsCount?: number;
  securityAlertsCount?: number;
  allowGallery?: boolean;
  hasGalleryPermission?: boolean;
  aiBlurFaces?: boolean;
  aiBlurNsfw?: boolean;
  aiNsfwStrict?: boolean;
  aiShieldRunning?: boolean;
  aiShieldAutonomous?: boolean;
  aiShieldNeedsConsent?: boolean;
  timelineCaptureEnabled?: boolean;
  timelineRunning?: boolean;
  timelineNeedsConsent?: boolean;
  parentManaged?: boolean;
  unpairRequestPending?: boolean;
  unpairRequestedAt?: number;
  pfsEnabled?: boolean;
  gpsTrackerState?: GpsTrackerState;
  gpsTrackingMode?: GpsTrackingMode;
  gpsPointsCount?: number;
  gpsTodayPointsCount?: number;
  offlineRecordingActive?: boolean;
  offlineRecordingMode?: 'audio' | 'video' | '';
  remoteTouchMuted?: boolean;
  remoteCurtainDimmed?: boolean;
  screenInteractive?: boolean;
  keyguardLocked?: boolean;
  p2pDataOpen?: boolean;
  permissionsHealth?: DevicePermissionsHealth;
  updatedAt: number;
}

export interface StreamRealtimeStats {
  rttMs: number;
  bitrateKbps: number;
  fps: number;
  width: number;
  height: number;
  packetsLost: number;
  codec: string;
  dtlsState: string;
  localFingerprint: string;
  remoteFingerprint: string;
}

export interface SnapshotItem {
  id: string;
  dataUrl: string;
  timestamp: number;
  deviceName: string;
  width: number;
  height: number;
}

export interface TurnServerSetting {
  urls: string;
  username?: string;
  credential?: string;
}

/* ==================== V6 1-RTT INSTANT E2EE PROTOCOL PAYLOADS ==================== */

export interface HelloWakeMsg {
  type: 'HELLO_WAKE';
  controllerId: string;
  tokenId: string;
  clientNonce: string;
  proofHex: string;
  clientEcdhPub?: string;
  autoStartStream: boolean;
  sessionId: string;
  mediaMode?: MediaSourceMode;
  cameraFacing: CameraFacingMode;
  enableAudio: boolean;
  quality: StreamQualityPreset;
  ts: number;
}

export interface HelloAckMsg {
  type: 'HELLO_ACK';
  deviceId: string;
  deviceName: string;
  echoClientNonce: string;
  serverNonce: string;
  serverProofHex: string;
  serverEcdhPub?: string;
  pfsEnabled?: boolean;
  sasCode: string;
  sasSymbols: string;
  portalState: 'standby' | 'streaming';
  batteryLevel: number;
  isCharging: boolean;
  networkType: string;
  cameraFacing: CameraFacingMode;
  mediaMode?: MediaSourceMode;
  micEnabled: boolean;
  intercomActive?: boolean;
  torchEnabled?: boolean;
  ringingActive?: boolean;
  uptimeSec: number;
  accessRole?: AccessProfileRole;
  accessName?: string;
  accessExpiresAt?: number | null;
  allowAudio?: boolean;
  allowSwitchCamera?: boolean;
  allowScreenShare?: boolean;
  allowContacts?: boolean;
  allowLocation?: boolean;
  allowDeviceInfo?: boolean;
  allowIntercom?: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
  activeAppLocksCount?: number;
  screenPausedUntilMs?: number;
  adminProtectionEnabled?: boolean;
  hasAdminPin?: boolean;
  deviceAdminActive?: boolean;
  lostModeEnabled?: boolean;
  curfewEnabled?: boolean;
  schoolModeUntilMs?: number;
  blockSettingsAndStore?: boolean;
  pendingRequestsCount?: number;
  securityAlertsCount?: number;
  allowGallery?: boolean;
  hasGalleryPermission?: boolean;
  aiBlurFaces?: boolean;
  aiBlurNsfw?: boolean;
  aiNsfwStrict?: boolean;
  aiShieldRunning?: boolean;
  aiShieldAutonomous?: boolean;
  aiShieldNeedsConsent?: boolean;
  timelineCaptureEnabled?: boolean;
  timelineRunning?: boolean;
  timelineNeedsConsent?: boolean;
  parentManaged?: boolean;
  unpairRequestPending?: boolean;
  unpairRequestedAt?: number;
  gpsTrackerState?: GpsTrackerState;
  gpsTrackingMode?: GpsTrackingMode;
  gpsPointsCount?: number;
  gpsTodayPointsCount?: number;
  offlineRecordingActive?: boolean;
  offlineRecordingMode?: 'audio' | 'video' | '';
  remoteTouchMuted?: boolean;
  remoteCurtainDimmed?: boolean;
  screenInteractive?: boolean;
  keyguardLocked?: boolean;
  p2pDataOpen?: boolean;
  permissionsHealth?: DevicePermissionsHealth;
  ts: number;
}

export interface PingStatusMsg {
  type: 'PING_STATUS';
  controllerId: string;
  tokenId?: string;
  ts: number;
}

export interface PortalStatusMsg {
  type: 'PORTAL_STATUS';
  deviceId: string;
  deviceName: string;
  portalState: 'standby' | 'streaming' | 'locked';
  paired: boolean;
  pairedTokenId: string | null;
  lockoutRemainingMs: number;
  failedAttempts: number;
  batteryLevel: number;
  isCharging: boolean;
  batteryTempC?: number;
  networkType: string;
  cameraFacing: CameraFacingMode;
  mediaMode?: MediaSourceMode;
  micEnabled: boolean;
  intercomActive?: boolean;
  torchEnabled?: boolean;
  ringingActive?: boolean;
  uptimeSec: number;
  accessRole?: AccessProfileRole;
  accessName?: string;
  accessExpiresAt?: number | null;
  allowAudio?: boolean;
  allowSwitchCamera?: boolean;
  allowScreenShare?: boolean;
  allowContacts?: boolean;
  allowLocation?: boolean;
  allowDeviceInfo?: boolean;
  allowIntercom?: boolean;
  allowSmsRelay?: boolean;
  allowDeviceControl?: boolean;
  activeAppLocksCount?: number;
  screenPausedUntilMs?: number;
  adminProtectionEnabled?: boolean;
  hasAdminPin?: boolean;
  deviceAdminActive?: boolean;
  lostModeEnabled?: boolean;
  curfewEnabled?: boolean;
  schoolModeUntilMs?: number;
  blockSettingsAndStore?: boolean;
  pendingRequestsCount?: number;
  securityAlertsCount?: number;
  allowGallery?: boolean;
  hasGalleryPermission?: boolean;
  aiBlurFaces?: boolean;
  aiBlurNsfw?: boolean;
  aiNsfwStrict?: boolean;
  aiShieldRunning?: boolean;
  aiShieldAutonomous?: boolean;
  aiShieldNeedsConsent?: boolean;
  timelineCaptureEnabled?: boolean;
  timelineRunning?: boolean;
  timelineNeedsConsent?: boolean;
  parentManaged?: boolean;
  unpairRequestPending?: boolean;
  unpairRequestedAt?: number;
  pfsEnabled?: boolean;
  gpsTrackerState?: GpsTrackerState;
  gpsTrackingMode?: GpsTrackingMode;
  gpsPointsCount?: number;
  gpsTodayPointsCount?: number;
  offlineRecordingActive?: boolean;
  offlineRecordingMode?: 'audio' | 'video' | '';
  remoteTouchMuted?: boolean;
  remoteCurtainDimmed?: boolean;
  screenInteractive?: boolean;
  keyguardLocked?: boolean;
  p2pDataOpen?: boolean;
  permissionsHealth?: DevicePermissionsHealth;
  ts: number;
}

export interface AuthErrMsg {
  type: 'AUTH_ERR';
  reason: 'LOCKED_OUT' | 'INVALID_PROOF' | 'ACCESS_EXPIRED' | 'ACCESS_REVOKED';
  message: string;
  lockoutRemainingMs: number;
  failedAttempts: number;
  ts: number;
}

export interface CmdStartStreamMsg {
  type: 'CMD_START_STREAM';
  sessionId: string;
  mediaMode?: MediaSourceMode | 'data';
  cameraFacing: CameraFacingMode;
  enableAudio: boolean;
  quality: StreamQualityPreset;
  ts: number;
}

export interface CmdStopStreamMsg {
  type: 'CMD_STOP_STREAM';
  sessionId: string;
  ts: number;
}

export interface CmdSwitchCameraMsg {
  type: 'CMD_SWITCH_CAMERA';
  sessionId: string;
  cameraFacing: CameraFacingMode;
  ts: number;
}

export interface CmdToggleMicMsg {
  type: 'CMD_TOGGLE_MIC';
  sessionId: string;
  enableAudio: boolean;
  ts: number;
}

export interface CmdIntercomStateMsg {
  type: 'CMD_INTERCOM_STATE';
  sessionId: string;
  active: boolean;
  ts: number;
}

export interface CmdGetContactsMsg {
  type: 'CMD_GET_CONTACTS';
  requestId: string;
  query?: string;
  ts: number;
}

export interface DataContactsMsg {
  type: 'DATA_CONTACTS';
  requestId: string;
  contacts: SharedContactItem[];
  totalCount: number;
  error?: string;
  ts: number;
}

export interface CmdGetLocationMsg {
  type: 'CMD_GET_LOCATION';
  requestId: string;
  ts: number;
}

export interface DataLocationMsg {
  type: 'DATA_LOCATION';
  requestId: string;
  location: SharedLocationData | null;
  trackerState?: GpsTrackerState;
  trackingMode?: GpsTrackingMode;
  error?: string;
  ts: number;
}

export interface CmdGetLocationHistoryMsg {
  type: 'CMD_GET_LOCATION_HISTORY';
  requestId: string;
  fromTs: number;
  toTs: number;
  maxPoints?: number;
  ts: number;
}

export interface CmdClearLocationHistoryMsg {
  type: 'CMD_CLEAR_LOCATION_HISTORY';
  ts: number;
}

export interface DataLocationHistoryMsg {
  type: 'DATA_LOCATION_HISTORY';
  requestId: string;
  chunkIndex: number;
  totalChunks: number;
  /** Compact tuples: [ts, lat, lng, acc, speedKmh, bat, dwellSec, providerCode] */
  points: [number, number, number, number, number, number, number, string][];
  rawPointCount: number;
  totalDistanceMeters: number;
  maxSpeedKmh: number;
  stopsCount: number;
  trackerState?: GpsTrackerState;
  trackingMode?: GpsTrackingMode;
  error?: string;
  ts: number;
}

export interface CmdGetDeviceInfoMsg {
  type: 'CMD_GET_DEVICE_INFO';
  requestId: string;
  ts: number;
}

export interface DataDeviceInfoMsg {
  type: 'DATA_DEVICE_INFO';
  requestId: string;
  info: SharedDeviceInfoData | null;
  error?: string;
  ts: number;
}

export interface CmdSendSmsMsg {
  type: 'CMD_SEND_SMS';
  requestId: string;
  phoneNumber: string;
  contactName?: string;
  message: string;
  includeGpsLink?: boolean;
  ts: number;
}

export interface DataSmsResultMsg {
  type: 'DATA_SMS_RESULT';
  requestId: string;
  success: boolean;
  phoneNumber: string;
  sentText?: string;
  error?: string;
  remainingQuota?: number;
  ts: number;
}

export interface CmdToggleTorchMsg {
  type: 'CMD_TOGGLE_TORCH';
  enable: boolean;
  ts: number;
}

export interface CmdRingDeviceMsg {
  type: 'CMD_RING_DEVICE';
  active: boolean;
  durationSec?: number;
  ts: number;
}

export interface AppUsageEntry {
  packageName: string;
  appName: string;
  usageSecondsToday: number;
  lastUsedAt: number;
  blockedUntilMs: number;
  dailyLimitMinutes?: number;
  bonusMinutesToday?: number;
  quotaExceeded?: boolean;
  schoolAllowed?: boolean;
}

export interface DailyScreenHistoryEntry {
  dateKey: string;
  dayLabel: string;
  totalSeconds: number;
  isToday: boolean;
}

export interface CurfewConfig {
  enabled: boolean;
  startMin: number;
  endMin: number;
  daysMask: number;
  activeNow: boolean;
  endTs: number;
}

export interface SchoolModeState {
  active: boolean;
  untilMs: number;
  allowedPackages: string[];
}

export interface LostModeState {
  enabled: boolean;
  message: string;
  phoneNumber: string;
}

export interface TimeExtensionRequestItem {
  id: string;
  packageName: string;
  appName: string;
  requestedMinutes: number;
  createdAt: number;
}

export interface GeofenceZoneItem {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  radiusMeters: number;
  inside: boolean | null;
  lastTransitionTs: number;
}

export interface SecurityEventEntry {
  id: string;
  timestamp: number;
  kind: 'intruder' | 'sim' | 'geofence' | 'battery' | 'bypass' | 'request' | 'admin' | 'speed' | 'keyword';
  title: string;
  detail: string;
  photoBase64?: string;
}

export interface AppGroupQuotaItem {
  id: string;
  name: string;
  packages: string[];
  dailyLimitMinutes: number;
  usedSecondsToday: number;
  bonusMinutesToday: number;
  quotaExceeded: boolean;
}

export interface UnlockMetricsData {
  unlocksToday: number;
  unlocksByHour: number[];
  firstUnlockTs: number;
  lastUnlockTs: number;
  avgSessionSeconds: number;
  shortChecksCount: number;
  schoolHoursUnlocks: number;
  compulsionIndex: number;
  compulsionLabel: string;
}

export interface HourlyTimelineApp {
  packageName: string;
  appName: string;
  seconds: number;
}

export interface HourlyTimelineSlot {
  hour: number;
  totalSeconds: number;
  unlocks: number;
  isNight: boolean;
  isSchoolHour: boolean;
  captureCount: number;
  topApps: HourlyTimelineApp[];
}

export interface WeeklyTrendsData {
  screenTimeThisWeekMin: number;
  screenTimePrevWeekMin: number;
  screenTimeDeltaPct?: number;
  avgDailyMinutesThisWeek: number;
  avgDailyMinutesPrevWeek: number;
  nightMinutesThisWeek: number;
  nightMinutesPrevWeek: number;
  nightDeltaPct?: number;
  avgDailyUnlocks7d: number;
  unlocksDeltaPct?: number;
}

export interface DataScreenTimeMsg {
  type: 'DATA_SCREEN_TIME';
  requestId: string;
  hasUsageAccess?: boolean;
  hasOverlayPermission?: boolean;
  deviceAdminActive?: boolean;
  totalScreenTimeSec?: number;
  currentPackage?: string | null;
  currentAppName?: string | null;
  screenPausedUntilMs?: number;
  apps?: AppUsageEntry[];
  groupQuotas?: AppGroupQuotaItem[];
  weeklyHistory?: DailyScreenHistoryEntry[];
  unlockMetrics?: UnlockMetricsData;
  hourlyTimeline?: HourlyTimelineSlot[];
  weeklyTrends?: WeeklyTrendsData;
  curfew?: CurfewConfig;
  schoolMode?: SchoolModeState;
  blockSettingsAndStore?: boolean;
  lostMode?: LostModeState;
  pendingRequests?: TimeExtensionRequestItem[];
  geofences?: GeofenceZoneItem[];
  securityEvents?: SecurityEventEntry[];
  systemStatus?: DataSystemStatusMsg;
  drivingReport?: DataDrivingReportMsg;
  shieldScore?: number;
  parentFreeModeUntilMs?: number;
  readOnlyUntilMs?: number;
  reelsSwipeLimit?: number;
  reelsCooldownMin?: number;
  reelsCooldownUntilMs?: number;
  reelsSwipesToday?: number;
  reelsSwipesSession?: number;
  incognitoBlockEnabled?: boolean;
  webKeywordGuardEnabled?: boolean;
  surgicalSettingsPinEnabled?: boolean;
  multiWindowGuardEnabled?: boolean;
  quickSettingsGuardEnabled?: boolean;
  backdoorGuardEnabled?: boolean;
  dnsVpnEnabled?: boolean;
  dnsVpnRunning?: boolean;
  dnsVpnConsented?: boolean;
  dnsCategories?: string[];
  dnsForceSafeSearch?: boolean;
  dnsCoupleAppWeb?: boolean;
  dnsBlacklist?: string[];
  dnsWhitelist?: string[];
  dnsBlockedKeywords?: string[];
  dnsBlockedTodayCount?: number;
  recentDnsLogs?: DnsLogEntry[];
  feedKillerTargets?: string[];
  globalDailyLimitMinutes?: number;
  globalDailyBonusMinutes?: number;
  globalDailyEffectiveMinutes?: number;
  globalDailyCapExceeded?: boolean;
  parentQuarantineNewApps?: boolean;
  blockedAppCategories?: string[];
  schedules?: KidsloxScheduleItem[];
  activeScheduleName?: string | null;
  mandatoryMessageText?: string;
  mandatoryMessageSentAtMs?: number;
  mandatoryMessageAckAtMs?: number;
  mandatoryMessagePending?: boolean;
  error?: string;
  ts: number;
}

export interface DataControlResultMsg {
  type: 'DATA_CONTROL_RESULT';
  requestId: string;
  action:
    | 'lock_screen'
    | 'app_lock'
    | 'screen_pause'
    | 'clear_locks'
    | 'set_admin_pin'
    | 'curfew'
    | 'app_quota'
    | 'app_group_quota'
    | 'school_mode'
    | 'anti_bypass'
    | 'lost_mode'
    | 'time_request'
    | 'geofence'
    | 'clear_events'
    | 'ai_shield'
    | 'remote_policy'
    | 'unpair_decision'
    | 'flash_screen'
    | 'gallery_delete'
    | 'gallery_quarantine'
    | 'gallery_restore'
    | 'gallery_delete_quarantine'
    | 'call_block'
    | 'recording_start'
    | 'recording_stop'
    | 'recording_delete'
    | 'system_control'
    | 'social_reply'
    | 'social_keywords'
    | 'social_clear'
    | 'social_list_threads'
    | 'social_get_messages'
    | 'timeline_config'
    | 'timeline_delete'
    | 'timeline_clear'
    | 'timeline_list'
    | 'timeline_get_image'
    | 'set_wallpaper'
    | 'advanced_controls';
  success: boolean;
  error?: string;
  ts: number;
}

export interface GalleryPhotoItem {
  id: string;
  name: string;
  album: string;
  dateTaken: number;
  width: number;
  height: number;
  thumbBase64: string;
  mediaType?: 'image' | 'video';
  durationSec?: number;
  sizeBytes?: number;
  quarantined?: boolean;
}

export interface GalleryAlbumItem {
  name: string;
  count: number;
}

export interface CmdGetGalleryMsg {
  type: 'CMD_GET_GALLERY';
  requestId: string;
  page: number;
  pageSize?: number;
  album?: string;
  ts: number;
}

export interface DataGalleryMsg {
  type: 'DATA_GALLERY';
  requestId: string;
  items: GalleryPhotoItem[];
  albums: GalleryAlbumItem[];
  page: number;
  totalCount: number;
  hasMore: boolean;
  quarantineCount?: number;
  canManageFiles?: boolean;
  error?: string;
  ts: number;
}

export interface CmdGalleryActionMsg {
  type: 'CMD_GALLERY_ACTION';
  requestId: string;
  action:
    | 'delete'
    | 'quarantine'
    | 'list_quarantine'
    | 'get_quarantine_photo'
    | 'restore_quarantine'
    | 'delete_quarantine';
  mediaId?: string;
  ts: number;
}

export interface DataQuarantineListMsg {
  type: 'DATA_QUARANTINE_LIST';
  requestId: string;
  items: GalleryPhotoItem[];
  totalCount: number;
  error?: string;
  ts: number;
}

export interface SmsThreadItem {
  threadId: string;
  address: string;
  contactName: string;
  snippet: string;
  lastDate: number;
  lastType: 'inbox' | 'sent';
  messageCount: number;
  unreadCount: number;
}

export interface SmsMessageItem {
  id: string;
  body: string;
  date: number;
  type: 'inbox' | 'sent';
  read: boolean;
}

export interface CmdGetSmsThreadsMsg {
  type: 'CMD_GET_SMS_THREADS';
  requestId: string;
  ts: number;
}

export interface DataSmsThreadsMsg {
  type: 'DATA_SMS_THREADS';
  requestId: string;
  threads: SmsThreadItem[];
  hasReadPermission: boolean;
  hasSendPermission: boolean;
  error?: string;
  ts: number;
}

export interface CmdGetSmsMessagesMsg {
  type: 'CMD_GET_SMS_MESSAGES';
  requestId: string;
  threadId: string;
  address?: string;
  ts: number;
}

export interface DataSmsMessagesMsg {
  type: 'DATA_SMS_MESSAGES';
  requestId: string;
  threadId: string;
  address: string;
  messages: SmsMessageItem[];
  error?: string;
  ts: number;
}

export interface CmdFlashScreenMsg {
  type: 'CMD_FLASH_SCREEN';
  requestId: string;
  mode: 'text' | 'image' | 'dismiss';
  text?: string;
  caption?: string;
  durationSec: number;
  chunkIndex?: number;
  totalChunks?: number;
  data?: string;
  ts: number;
}

export interface CmdGetGalleryPhotoMsg {
  type: 'CMD_GET_GALLERY_PHOTO';
  requestId: string;
  mediaId: string;
  ts: number;
}

export interface DataGalleryPhotoMsg {
  type: 'DATA_GALLERY_PHOTO';
  requestId: string;
  mediaId: string;
  mimeType?: string;
  chunkIndex: number;
  totalChunks: number;
  data: string;
  error?: string;
  ts: number;
}

export interface CmdSetAiShieldMsg {
  type: 'CMD_SET_AI_SHIELD';
  requestId: string;
  blurFaces?: boolean;
  blurNsfw?: boolean;
  nsfwStrict?: boolean;
  ts: number;
}

export interface CmdSetRemotePolicyMsg {
  type: 'CMD_SET_REMOTE_POLICY';
  requestId: string;
  allowLocation?: boolean;
  allowLocationHistory?: boolean;
  gpsTrackingMode?: GpsTrackingMode;
  allowContacts?: boolean;
  allowSmsRelay?: boolean;
  allowGallery?: boolean;
  allowIntercom?: boolean;
  allowDeviceInfo?: boolean;
  ts: number;
}

export interface PairHelloMsg {
  type: 'PAIR_HELLO';
  deviceId: string;
  deviceName: string;
  ts: number;
}

export interface PairBindMsg {
  type: 'PAIR_BIND';
  familyKey: string;
  deviceCode: string;
  adminPin?: string;
  ts: number;
}

export interface PairConfirmedMsg {
  type: 'PAIR_CONFIRMED';
  deviceId: string;
  deviceName: string;
  deviceCode: string;
  ts: number;
}

export interface FamilyDiscoverMsg {
  type: 'FAMILY_DISCOVER';
  ts: number;
}

export interface FamilyAnnounceMsg {
  type: 'FAMILY_ANNOUNCE';
  deviceId: string;
  deviceName: string;
  deviceCode: string;
  batteryLevel: number;
  isCharging: boolean;
  portalState: string;
  pendingRequestsCount?: number;
  unpairRequestPending?: boolean;
  activeAppLocksCount?: number;
  screenPausedUntilMs?: number;
  lostModeEnabled?: boolean;
  ts: number;
}

export interface CmdLockScreenMsg {
  type: 'CMD_LOCK_SCREEN';
  requestId: string;
  ts: number;
}

export interface CmdGetScreenTimeMsg {
  type: 'CMD_GET_SCREEN_TIME';
  requestId: string;
  ts: number;
}

export interface CmdSetAppLockMsg {
  type: 'CMD_SET_APP_LOCK';
  requestId: string;
  packageName: string;
  appName: string;
  durationMinutes: number;
  untilMs?: number;
  ts: number;
}

export interface CmdSetScreenPauseMsg {
  type: 'CMD_SET_SCREEN_PAUSE';
  requestId: string;
  durationMinutes: number;
  lockImmediately?: boolean;
  ts: number;
}

export interface CmdClearAllAppLocksMsg {
  type: 'CMD_CLEAR_ALL_APP_LOCKS';
  requestId: string;
  ts: number;
}

export interface CmdSetAdminPinMsg {
  type: 'CMD_SET_ADMIN_PIN';
  requestId: string;
  newPin: string;
  enableProtection?: boolean;
  ts: number;
}

export interface CmdSetCurfewMsg {
  type: 'CMD_SET_CURFEW';
  requestId: string;
  enabled: boolean;
  startMin: number;
  endMin: number;
  daysMask: number;
  ts: number;
}

export interface CmdSetAppQuotaMsg {
  type: 'CMD_SET_APP_QUOTA';
  requestId: string;
  packageName: string;
  appName: string;
  dailyLimitMinutes: number;
  ts: number;
}

export interface CmdSaveAppGroupQuotaMsg {
  type: 'CMD_SAVE_APP_GROUP_QUOTA';
  requestId: string;
  id?: string;
  name?: string;
  packages?: string[];
  dailyLimitMinutes?: number;
  delete?: boolean;
  ts: number;
}

export interface CmdSetSchoolModeMsg {
  type: 'CMD_SET_SCHOOL_MODE';
  requestId: string;
  durationMinutes?: number;
  allowedPackages?: string[];
  ts: number;
}

export interface CmdSetAntiBypassMsg {
  type: 'CMD_SET_ANTI_BYPASS';
  requestId: string;
  enabled: boolean;
  ts: number;
}

export interface CmdSetLostModeMsg {
  type: 'CMD_SET_LOST_MODE';
  requestId: string;
  enabled: boolean;
  message?: string;
  phoneNumber?: string;
  ringNow?: boolean;
  ts: number;
}

export interface CmdRespondTimeRequestMsg {
  type: 'CMD_RESPOND_TIME_REQUEST';
  requestId: string;
  timeRequestId: string;
  approve: boolean;
  grantMinutes?: number;
  ts: number;
}

export interface CmdSaveGeofenceMsg {
  type: 'CMD_SAVE_GEOFENCE';
  requestId: string;
  id?: string;
  name?: string;
  latitude?: number;
  longitude?: number;
  radiusMeters?: number;
  delete?: boolean;
  ts: number;
}

export interface CmdClearSecurityEventsMsg {
  type: 'CMD_CLEAR_SECURITY_EVENTS';
  requestId: string;
  ts: number;
}

export interface CmdUnpairDecisionMsg {
  type: 'CMD_UNPAIR_DECISION';
  requestId: string;
  approve: boolean;
  ts: number;
}

export interface CmdSpeakTextMsg {
  type: 'CMD_SPEAK_TEXT';
  text: string;
  ts: number;
}

export interface SdpOfferMsg {
  type: 'SDP_OFFER';
  sessionId: string;
  sdp: string;
  fingerprint: string;
  ts: number;
}

export interface SdpAnswerMsg {
  type: 'SDP_ANSWER';
  sessionId: string;
  sdp: string;
  fingerprint: string;
}

export interface IceCandidateMsg {
  type: 'ICE_CANDIDATE';
  sessionId: string;
  candidate: string;
  sdpMid: string | null;
  sdpMLineIndex: number | null;
  ts: number;
}

export interface StreamStateMsg {
  type: 'STREAM_STATE';
  sessionId: string;
  state: 'starting' | 'streaming' | 'standby' | 'error' | 'expired' | 'revoked';
  cameraFacing: CameraFacingMode;
  mediaMode?: MediaSourceMode;
  micEnabled: boolean;
  error?: string;
  ts: number;
}

export interface CallLogEntry {
  id: string;
  number: string;
  contactName: string;
  type: 'incoming' | 'outgoing' | 'missed' | 'rejected' | 'blocked';
  date: number;
  durationSec: number;
  blocked: boolean;
}

export interface PhoneRuleEntry {
  number: string;
  label: string;
  addedAt: number;
}

export interface CmdGetCallLogMsg {
  type: 'CMD_GET_CALL_LOG';
  requestId: string;
  ts: number;
}

export interface DataCallLogMsg {
  type: 'DATA_CALL_LOG';
  requestId: string;
  calls: CallLogEntry[];
  blockedNumbers: PhoneRuleEntry[];
  allowedNumbers: PhoneRuleEntry[];
  blockUnknownCalls: boolean;
  callWhitelistOnly: boolean;
  hasCallLogPermission: boolean;
  hasCallScreeningRole: boolean;
  error?: string;
  ts: number;
}

export interface CmdCallBlockRuleMsg {
  type: 'CMD_CALL_BLOCK_RULE';
  requestId: string;
  action: 'add_block' | 'remove_block' | 'add_allow' | 'remove_allow' | 'set_flags';
  number?: string;
  label?: string;
  blockUnknownCalls?: boolean;
  callWhitelistOnly?: boolean;
  ts: number;
}

export interface OfflineRecordingItem {
  id: string;
  mode: 'audio' | 'video';
  mimeType: string;
  startedAt: number;
  durationSec: number;
  sizeBytes: number;
}

export interface CmdRecordingActionMsg {
  type: 'CMD_RECORDING_ACTION';
  requestId: string;
  action: 'list' | 'start' | 'stop' | 'delete' | 'get_file';
  mode?: 'audio' | 'video';
  durationMinutes?: number;
  durationSec?: number;
  facing?: CameraFacingMode;
  recordingId?: string;
  ts: number;
}

export interface DataRecordingsMsg {
  type: 'DATA_RECORDINGS';
  requestId: string;
  items: OfflineRecordingItem[];
  isRecording: boolean;
  activeMode: 'audio' | 'video';
  activeStartedAt: number;
  activeTargetEndAt: number;
  error?: string;
  ts: number;
}

export interface DataRecordingFileMsg {
  type: 'DATA_RECORDING_FILE';
  requestId: string;
  recordingId: string;
  mimeType: string;
  chunkIndex: number;
  totalChunks: number;
  data: string;
  error?: string;
  ts: number;
}

export interface InstalledAppInventoryItem {
  packageName: string;
  appName: string;
  versionName: string;
  installedAt: number;
  updatedAt: number;
  isSystem: boolean;
  sideloaded: boolean;
  hasLauncher: boolean;
  mdmHidden?: boolean;
  mdmSuspended?: boolean;
}

export interface DrivingSafetyState {
  enabled: boolean;
  thresholdKmh: number;
  suspendApps: boolean;
  silentRinger: boolean;
  activeNow: boolean;
  lastSpeedKmh: number;
}

export interface OtaUpdateStatus {
  deviceOwner: boolean;
  installedVersionName: string;
  installedVersionCode: number;
  latestReleaseTag: string;
  lastAppliedTag: string;
  updateAvailable: boolean;
  autoOtaEnabled: boolean;
  forceRebootOnUpdate: boolean;
  otaState: 'idle' | 'checking' | 'available' | 'downloading' | 'verifying' | 'installing' | 'installed' | 'up_to_date' | 'error' | string;
  otaMessage: string;
  otaProgressPct: number;
  lastCheckMs: number;
}

export type MdmRestrictionTarget =
  | 'wallpaper'
  | 'location'
  | 'date_time'
  | 'unknown_sources'
  | 'install_apps'
  | 'uninstall_apps'
  | 'safe_boot'
  | 'factory_reset'
  | 'usb_debug'
  | 'screenshots'
  | 'camera'
  | 'tethering'
  | 'multi_user'
  | 'apps_control'
  | 'vpn_dns'
  | 'usb_media'
  | 'airplane_mode'
  | 'status_bar'
  | 'always_on_vpn'
  | 'mute_mic'
  | 'block_volume'
  | 'block_wifi'
  | 'block_bluetooth'
  | 'block_sms'
  | 'block_calls'
  | 'block_config_mobile'
  | 'block_data_roaming'
  | 'block_nfc'
  | 'block_share_location'
  | 'block_autofill'
  | 'block_create_windows'
  | 'block_modify_accounts'
  | 'block_config_credentials'
  | 'block_network_reset'
  | 'block_config_brightness'
  | 'block_config_screen_timeout'
  | 'block_ambient_display'
  | 'block_print'
  | 'block_content_capture'
  | 'mute_master_volume'
  | 'lock_keyguard_camera'
  | 'disable_keyguard'
  | 'keep_screen_on_plugged';

export interface KidsloxScheduleItem {
  id: string;
  name: string;
  mode: 'locked' | 'child';
  startMin: number;
  endMin: number;
  daysMask: number;
  enabled: boolean;
}

export interface CmdSetAdvancedControlsMsg {
  type: 'CMD_SET_ADVANCED_CONTROLS';
  requestId: string;
  deviceMode?: 'locked' | 'child' | 'parent';
  lockMinutes?: number;
  parentFreeMinutes?: number;
  readOnlyMinutes?: number;
  reelsSwipeLimit?: number;
  reelsCooldownMin?: number;
  resetReelsCooldown?: boolean;
  incognitoBlockEnabled?: boolean;
  webKeywordGuardEnabled?: boolean;
  surgicalSettingsPinEnabled?: boolean;
  multiWindowGuardEnabled?: boolean;
  quickSettingsGuardEnabled?: boolean;
  backdoorGuardEnabled?: boolean;
  dnsVpnEnabled?: boolean;
  dnsCategories?: string[];
  dnsForceSafeSearch?: boolean;
  dnsCoupleAppWeb?: boolean;
  dnsBlacklist?: string[];
  dnsWhitelist?: string[];
  dnsBlockedKeywords?: string[];
  feedKillerTargets?: string[];
  globalDailyLimitMinutes?: number;
  globalDailyBonusDelta?: number;
  parentQuarantineNewApps?: boolean;
  blockedAppCategories?: string[];
  schedules?: KidsloxScheduleItem[];
  mandatoryMessageText?: string;
  clearMandatoryMessage?: boolean;
  ts: number;
}

export interface CmdSystemControlMsg {
  type: 'CMD_SYSTEM_CONTROL';
  requestId: string;
  action:
    | 'get_status'
    | 'set_volume'
    | 'set_ringer'
    | 'set_brightness'
    | 'launch_app'
    | 'uninstall_app'
    | 'check_update'
    | 'install_update'
    | 'mdm_hide_app'
    | 'mdm_suspend_app'
    | 'mdm_set_restriction'
    | 'mdm_set_screen_timeout'
    | 'mdm_lock_now'
    | 'mdm_reboot'
    | 'mdm_harden_all'
    | 'set_driving_safety'
    | 'mdm_force_stop_app'
    | 'mdm_kiosk_app'
    | 'mdm_set_ota_policy'
    | 'mdm_check_update'
    | 'mdm_force_update'
    | 'mdm_set_lock_message'
    | 'mdm_clear_app_data';
  stream?: 'music' | 'ring' | 'alarm';
  percent?: number;
  mode?: 'normal' | 'vibrate' | 'silent';
  packageName?: string;
  hidden?: boolean;
  suspended?: boolean;
  message?: string;
  lockMessage?: string;
  target?: MdmRestrictionTarget;
  enabled?: boolean;
  timeoutSec?: number;
  thresholdKmh?: number;
  suspendApps?: boolean;
  silentRinger?: boolean;
  autoOtaEnabled?: boolean;
  forceRebootOnUpdate?: boolean;
  forceReinstall?: boolean;
  ts: number;
}

export interface AppUpdateStatus {
  currentVersion: string;
  currentVersionCode: number;
  latestTag: string;
  updateAvailable: boolean;
  readyVersion?: string;
  readyVersionCode?: number;
  downloading: boolean;
  canInstallUnknownApps: boolean;
  lastCheckMs: number;
  statusMessage?: string;
  error?: string;
}

export interface DataSystemStatusMsg {
  type: 'DATA_SYSTEM_STATUS';
  requestId: string;
  volumeMusic: number;
  volumeRing: number;
  volumeAlarm: number;
  ringerMode: 'normal' | 'vibrate' | 'silent';
  brightnessPct: number;
  canWriteSettings: boolean;
  freeStorageMb: number;
  totalStorageMb: number;
  freeRamMb: number;
  totalRamMb: number;
  batteryTempC: number;
  wifiSummary: string;
  androidVersion: string;
  model: string;
  mdmDeviceOwner?: boolean;
  mdmLockWallpaper?: boolean;
  mdmLockLocation?: boolean;
  mdmMaxScreenTimeoutSec?: number;
  mdmLockDateTime?: boolean;
  mdmBlockUnknownSources?: boolean;
  mdmBlockInstallApps?: boolean;
  mdmBlockUninstallApps?: boolean;
  mdmBlockSafeBoot?: boolean;
  mdmBlockFactoryReset?: boolean;
  mdmBlockUsbDebug?: boolean;
  mdmBlockScreenshots?: boolean;
  mdmDisableCamera?: boolean;
  mdmBlockTethering?: boolean;
  mdmBlockMultiUser?: boolean;
  mdmBlockAppsControl?: boolean;
  mdmBlockVpnDns?: boolean;
  mdmBlockUsbMedia?: boolean;
  mdmBlockAirplaneMode?: boolean;
  mdmDisableStatusBar?: boolean;
  mdmAlwaysOnVpn?: boolean;
  mdmMuteMic?: boolean;
  mdmBlockVolume?: boolean;
  mdmBlockWifi?: boolean;
  mdmBlockBluetooth?: boolean;
  mdmBlockSms?: boolean;
  mdmBlockCalls?: boolean;
  mdmBlockConfigMobile?: boolean;
  mdmBlockDataRoaming?: boolean;
  mdmBlockNfc?: boolean;
  mdmBlockShareLocation?: boolean;
  mdmBlockAutofill?: boolean;
  mdmBlockCreateWindows?: boolean;
  mdmBlockModifyAccounts?: boolean;
  mdmBlockConfigCredentials?: boolean;
  mdmBlockNetworkReset?: boolean;
  mdmBlockConfigBrightness?: boolean;
  mdmBlockConfigScreenTimeout?: boolean;
  mdmBlockAmbientDisplay?: boolean;
  mdmBlockPrint?: boolean;
  mdmBlockContentCapture?: boolean;
  mdmMuteMasterVolume?: boolean;
  mdmLockKeyguardCamera?: boolean;
  mdmDisableKeyguard?: boolean;
  mdmKeepScreenOnPlugged?: boolean;
  mdmLockScreenMessage?: string;
  mdmKioskPackage?: string;
  otaStatus?: OtaUpdateStatus;
  appUpdate?: AppUpdateStatus;
  shieldScore?: number;
  mdmSuspendMessage?: string;
  drivingSafety?: DrivingSafetyState;
  installedApps: InstalledAppInventoryItem[];
  ts: number;
}

export interface SocialThreadItem {
  threadKey: string;
  packageName: string;
  appLabel: string;
  sender: string;
  subText?: string;
  lastAuthor?: string;
  lastMediaType?: 'photo' | 'audio' | 'video' | 'file' | '';
  snippet: string;
  lastDate: number;
  lastDirection: 'in' | 'out';
  messageCount: number;
  canReply: boolean;
}

export interface SocialMessageItem {
  id: string;
  sender: string;
  author?: string;
  subText?: string;
  mediaType?: 'photo' | 'audio' | 'video' | 'file' | '';
  thumbBase64?: string;
  body: string;
  timestamp: number;
  direction: 'in' | 'out';
}

export interface CmdSocialActionMsg {
  type: 'CMD_SOCIAL_ACTION';
  requestId: string;
  action: 'list_threads' | 'get_messages' | 'reply' | 'set_keywords' | 'clear';
  appFilter?: string;
  threadKey?: string;
  body?: string;
  keywords?: string[];
  ts: number;
}

export interface DataSocialThreadsMsg {
  type: 'DATA_SOCIAL_THREADS';
  requestId: string;
  threads: SocialThreadItem[];
  apps: string[];
  keywords: string[];
  hasNotificationAccess: boolean;
  totalMessages: number;
  error?: string;
  ts: number;
}

export interface DataSocialMessagesMsg {
  type: 'DATA_SOCIAL_MESSAGES';
  requestId: string;
  threadKey: string;
  canReply: boolean;
  messages: SocialMessageItem[];
  error?: string;
  ts: number;
}

export interface InsightTopContact {
  name: string;
  totalCount: number;
  socialCount: number;
  smsCount: number;
  callCount: number;
  callMinutes: number;
  channels: string[];
  lastTimestamp: number;
  isNewIntensive: boolean;
}

export interface InsightTopicItem {
  id: string;
  label: string;
  count: number;
  percent: number;
  alert: boolean;
  sampleWords: string[];
}

export interface InsightWordItem {
  word: string;
  count: number;
}

export interface InsightNightUsage {
  available: boolean;
  totalNightMinutes7d: number;
  latestNightTimestamp: number;
  topNightApps: {
    packageName: string;
    appName: string;
    minutes: number;
  }[];
}

export interface CmdGetInsightsMsg {
  type: 'CMD_GET_INSIGHTS';
  requestId: string;
  ts: number;
}

export interface DataInsightsMsg {
  type: 'DATA_INSIGHTS';
  requestId: string;
  generatedAt?: number;
  analyzedMessagesCount?: number;
  analyzedCallsCount?: number;
  topContacts: InsightTopContact[];
  topics: InsightTopicItem[];
  recurringWords: InsightWordItem[];
  nightUsage?: InsightNightUsage;
  error?: string;
  ts: number;
}

export interface TimelineCaptureItem {
  id: string;
  packageName: string;
  appName: string;
  timestamp: number;
  thumbBase64: string;
}

export interface CmdTimelineActionMsg {
  type: 'CMD_TIMELINE_ACTION';
  requestId: string;
  action: 'list' | 'configure' | 'get_image' | 'delete' | 'clear';
  page?: number;
  pageSize?: number;
  enabled?: boolean;
  intervalSec?: number;
  monitoredPackages?: string[];
  captureId?: string;
  ts: number;
}

export interface DataTimelineMsg {
  type: 'DATA_TIMELINE';
  requestId: string;
  items: TimelineCaptureItem[];
  page: number;
  totalCount: number;
  hasMore: boolean;
  enabled: boolean;
  intervalSec: number;
  monitoredPackages: string[];
  running: boolean;
  needsConsent: boolean;
  error?: string;
  ts: number;
}

export interface DataTimelineImageMsg {
  type: 'DATA_TIMELINE_IMAGE';
  requestId: string;
  captureId: string;
  chunkIndex: number;
  totalChunks: number;
  data: string;
  error?: string;
  ts: number;
}

export interface CmdSetWallpaperMsg {
  type: 'CMD_SET_WALLPAPER';
  requestId: string;
  target: 'home' | 'lock' | 'both';
  chunkIndex: number;
  totalChunks: number;
  data: string;
  ts: number;
}

export interface DrivingEventItem {
  id: string;
  timestamp: number;
  kind: 'harsh_brake' | 'harsh_accel' | 'sharp_turn' | 'phone_use' | 'overspeed';
  severity: 'medium' | 'high';
  speedKmh: number;
  latitude: number;
  longitude: number;
  detail: string;
}

export interface CmdGetDrivingReportMsg {
  type: 'CMD_GET_DRIVING_REPORT';
  requestId: string;
  days?: number;
  ts: number;
}

export interface DataDrivingReportMsg {
  type: 'DATA_DRIVING_REPORT';
  requestId: string;
  days: number;
  score: number;
  totalDistanceKm: number;
  maxSpeedKmh: number;
  harshBrakes: number;
  harshAccels: number;
  sharpTurns: number;
  phoneUseCount: number;
  overspeedCount: number;
  events: DrivingEventItem[];
  error?: string;
  ts: number;
}

export interface CmdRemoteControlMsg {
  type: 'CMD_REMOTE_CONTROL';
  requestId: string;
  action:
    | 'tap'
    | 'double_tap'
    | 'long_press'
    | 'swipe'
    | 'swipe_unlock'
    | 'path_gesture'
    | 'hold_drag'
    | 'pinch_in'
    | 'pinch_out'
    | 'back'
    | 'home'
    | 'recents'
    | 'notifications'
    | 'quick_settings'
    | 'dismiss_shade'
    | 'power_dialog'
    | 'split_screen'
    | 'take_system_screenshot'
    | 'lock'
    | 'wake_screen'
    | 'wake_and_curtain'
    | 'unlock_pin'
    | 'unlock_pattern'
    | 'input_text'
    | 'input_append'
    | 'key_enter'
    | 'key_backspace'
    | 'key_clear'
    | 'key_select_all'
    | 'key_copy'
    | 'key_cut'
    | 'key_paste'
    | 'key_tab'
    | 'set_clipboard'
    | 'get_clipboard'
    | 'open_url'
    | 'launch_app'
    | 'media_play_pause'
    | 'media_next'
    | 'media_prev'
    | 'volume_up'
    | 'volume_down'
    | 'volume_mute'
    | 'set_touch_mute'
    | 'set_curtain_dim'
    | 'set_keep_awake'
    | 'set_brightness'
    | 'set_rotation'
    | 'set_stream_push'
    | 'set_hd_quality'
    | 'show_pointer'
    | 'inspect_ui_tree'
    | 'get_frame';
  x?: number;
  y?: number;
  x2?: number;
  y2?: number;
  points?: Array<[number, number]>;
  scale?: number;
  durationMs?: number;
  text?: string;
  packageName?: string;
  muted?: boolean;
  enabled?: boolean;
  value?: number;
  mode?: string;
  sharpText?: boolean;
  maxWidth?: number;
  quality?: number;
  lastFrameHash?: string;
  forceFresh?: boolean;
  ts: number;
}

export interface RemoteUiNodeItem {
  label: string;
  x: number;
  y: number;
  w: number;
  h: number;
  clickable?: boolean;
  editable?: boolean;
  scrollable?: boolean;
  checked?: boolean;
}

export interface DataRemoteUiTreeMsg {
  type: 'DATA_REMOTE_UI_TREE';
  requestId: string;
  activeAppName?: string;
  activeAppPackage?: string;
  nodes: RemoteUiNodeItem[];
  ts: number;
}

export interface DataRemoteClipboardMsg {
  type: 'DATA_REMOTE_CLIPBOARD';
  requestId: string;
  text: string;
  error?: string;
  ts: number;
}

export interface LocalAiModelItem {
  id: string;
  name: string;
  subtitle: string;
  badge: string;
  expectedMb: number;
  minRamGb: number;
  downloaded: boolean;
  sizeMb: number;
  partialMb: number;
}

export interface LocalAiHardwareInfo {
  models: LocalAiModelItem[];
  recommendedModelId: string;
  deviceModel: string;
  totalRamGb: number;
  availableRamGb: number;
  freeStorageGb: number;
  isDownloading: boolean;
  downloadingModelId: string;
  downloadProgressPct: number;
  downloadedMb: number;
  totalMb: number;
  downloadSpeedMbSec: number;
  downloadError?: string;
}

export interface LocalAiChatMessage {
  id: string;
  role: 'user' | 'ai' | 'system';
  text: string;
  actionsSummary?: string;
  usedLlm?: boolean;
  engineLabel?: string;
  timestamp: number;
}

export interface LocalAiDecisionItem {
  id: string;
  timestamp: number;
  trigger: string;
  appName: string;
  reasoning: string;
  actions: string[];
  usedLlm?: boolean;
}

export type LocalAiEngineMode = 'instant_native' | 'cloud_api' | 'local_lite';
export type LocalAiCloudProvider = 'groq' | 'gemini' | 'openrouter' | 'custom';
export type LocalAiPersonality = 'girlfriend' | 'humain' | 'bienveillant' | 'coach' | 'strict';

export interface CmdLocalAiMsg {
  type: 'CMD_LOCAL_AI';
  requestId: string;
  action:
    | 'status'
    | 'update_config'
    | 'download_model'
    | 'cancel_download'
    | 'delete_model'
    | 'load_model'
    | 'unload_model'
    | 'test_cloud'
    | 'cleanup_legacy_models'
    | 'chat'
    | 'analyze_now'
    | 'release_all'
    | 'clear_chat'
    | 'clear_decisions'
    | 'clear_memory';
  enabled?: boolean;
  autonomousLoopEnabled?: boolean;
  allowFullControl?: boolean;
  engineMode?: LocalAiEngineMode;
  aiName?: string;
  cloudProvider?: LocalAiCloudProvider;
  cloudApiKey?: string;
  cloudModel?: string;
  cloudBaseUrl?: string;
  selectedModelId?: string;
  modelId?: string;
  backendPreference?: 'auto' | 'cpu' | 'gpu';
  personality?: LocalAiPersonality;
  customDirective?: string;
  checkIntervalSec?: number;
  text?: string;
  ts: number;
}

export interface DataLocalAiStatusMsg {
  type: 'DATA_LOCAL_AI_STATUS';
  requestId: string;
  enabled: boolean;
  autonomousLoopEnabled: boolean;
  allowFullControl: boolean;
  engineMode?: LocalAiEngineMode;
  aiName?: string;
  cloudProvider?: LocalAiCloudProvider;
  hasCloudApiKey?: boolean;
  cloudApiKeyHint?: string;
  cloudModel?: string;
  cloudBaseUrl?: string;
  selectedModelId: string;
  backendPreference: 'auto' | 'cpu' | 'gpu';
  personality: LocalAiPersonality;
  customDirective: string;
  checkIntervalSec: number;
  trustScore: number;
  mood: string;
  lastEvaluationAtMs: number;
  activePromiseSummary: string;
  activePromiseUntilMs: number;
  activePromiseAfterAction: string;
  memoryNotes: string[];
  chatMessages: LocalAiChatMessage[];
  decisions: LocalAiDecisionItem[];
  engineState: 'unloaded' | 'loading' | 'ready' | 'generating' | 'error';
  loadedModelId: string;
  activeBackend: string;
  lastLatencyMs: number;
  lastTokensPerSec: number;
  engineError?: string;
  hardware: LocalAiHardwareInfo;
  ok?: boolean;
  message?: string;
  ts: number;
}

export interface DataRemoteScreenFrameMsg {
  type: 'DATA_REMOTE_SCREEN_FRAME';
  requestId: string;
  base64?: string;
  blobUrl?: string;
  mimeType?: string;
  width: number;
  height: number;
  frameBytes?: number;
  frameHash?: string;
  unchanged?: boolean;
  touchMuted?: boolean;
  curtainDimmed?: boolean;
  screenInteractive?: boolean;
  keyguardLocked?: boolean;
  keepAwake?: boolean;
  brightnessPct?: number;
  rotationMode?: 'auto' | 'portrait' | 'landscape';
  activeAppName?: string;
  activeAppPackage?: string;
  error?: string;
  ts: number;
}

export interface FamilyChatMessageItem {
  id: string;
  sender: 'parent' | 'child';
  text: string;
  isSos?: boolean;
  latitude?: number;
  longitude?: number;
  batteryLevel?: number;
  timestamp: number;
}

export interface CmdFamilyChatMsg {
  type: 'CMD_FAMILY_CHAT';
  requestId: string;
  action: 'list' | 'send' | 'clear';
  text?: string;
  ts: number;
}

export interface DataFamilyChatMsg {
  type: 'DATA_FAMILY_CHAT';
  requestId: string;
  messages: FamilyChatMessageItem[];
  ts: number;
}

export type SignalMessage =
  | HelloWakeMsg
  | HelloAckMsg
  | PingStatusMsg
  | PortalStatusMsg
  | AuthErrMsg
  | CmdStartStreamMsg
  | CmdStopStreamMsg
  | CmdSwitchCameraMsg
  | CmdToggleMicMsg
  | CmdIntercomStateMsg
  | CmdGetContactsMsg
  | DataContactsMsg
  | CmdGetLocationMsg
  | DataLocationMsg
  | CmdGetLocationHistoryMsg
  | CmdClearLocationHistoryMsg
  | DataLocationHistoryMsg
  | CmdGetDeviceInfoMsg
  | DataDeviceInfoMsg
  | CmdSendSmsMsg
  | DataSmsResultMsg
  | CmdToggleTorchMsg
  | CmdRingDeviceMsg
  | CmdSpeakTextMsg
  | CmdLockScreenMsg
  | CmdGetScreenTimeMsg
  | CmdSetAppLockMsg
  | CmdSetScreenPauseMsg
  | CmdClearAllAppLocksMsg
  | CmdSetAdminPinMsg
  | CmdSetCurfewMsg
  | CmdSetAppQuotaMsg
  | CmdSaveAppGroupQuotaMsg
  | CmdSetSchoolModeMsg
  | CmdSetAntiBypassMsg
  | CmdSetLostModeMsg
  | CmdRespondTimeRequestMsg
  | CmdSaveGeofenceMsg
  | CmdClearSecurityEventsMsg
  | CmdGetGalleryMsg
  | DataGalleryMsg
  | CmdGetGalleryPhotoMsg
  | DataGalleryPhotoMsg
  | CmdGalleryActionMsg
  | DataQuarantineListMsg
  | CmdGetSmsThreadsMsg
  | DataSmsThreadsMsg
  | CmdGetSmsMessagesMsg
  | DataSmsMessagesMsg
  | CmdFlashScreenMsg
  | CmdGetCallLogMsg
  | DataCallLogMsg
  | CmdCallBlockRuleMsg
  | CmdRecordingActionMsg
  | DataRecordingsMsg
  | DataRecordingFileMsg
  | CmdSystemControlMsg
  | CmdSetAdvancedControlsMsg
  | DataSystemStatusMsg
  | CmdSocialActionMsg
  | DataSocialThreadsMsg
  | DataSocialMessagesMsg
  | CmdGetInsightsMsg
  | DataInsightsMsg
  | CmdTimelineActionMsg
  | DataTimelineMsg
  | DataTimelineImageMsg
  | CmdSetWallpaperMsg
  | CmdGetDrivingReportMsg
  | DataDrivingReportMsg
  | CmdSetAiShieldMsg
  | CmdSetRemotePolicyMsg
  | CmdUnpairDecisionMsg
  | PairHelloMsg
  | PairBindMsg
  | PairConfirmedMsg
  | FamilyDiscoverMsg
  | FamilyAnnounceMsg
  | DataScreenTimeMsg
  | DataControlResultMsg
  | SdpOfferMsg
  | SdpAnswerMsg
  | IceCandidateMsg
  | StreamStateMsg
  | CmdRemoteControlMsg
  | DataRemoteScreenFrameMsg
  | DataRemoteUiTreeMsg
  | DataRemoteClipboardMsg
  | CmdLocalAiMsg
  | DataLocalAiStatusMsg
  | CmdFamilyChatMsg
  | DataFamilyChatMsg;

/* ==================== ANDROID NATIVE PLUGIN TYPES ==================== */

export interface NativePermissionStatus {
  camera: boolean;
  microphone: boolean;
  notifications: boolean;
  batteryOptimizationIgnored: boolean;
  contacts: boolean;
  location: boolean;
  backgroundLocation?: boolean;
  sms?: boolean;
  readSms?: boolean;
  callLog?: boolean;
  callScreening?: boolean;
  notificationListener?: boolean;
  writeSettings?: boolean;
  gallery?: boolean;
  storageManage?: boolean;
  usageAccess?: boolean;
  overlay?: boolean;
  accessibilityService?: boolean;
  vpnConsent?: boolean;
  activityRecognition?: boolean;
  screenShareReady: boolean;
}

export interface DnsLogEntry {
  timestamp: number;
  domain: string;
  category: string;
  blocked: boolean;
}

export interface SelfControlSessionQuota {
  packageName: string;
  appName: string;
  maxSessionMin: number;
  cooldownMin: number;
  cooldownUntilMs?: number;
}

export interface SelfControlScheduleSlot {
  id: string;
  name: string;
  startMin: number;
  endMin: number;
  daysMask: number;
  mode: 'focus' | 'block_social' | 'sleep';
  blockedPackages: string[];
}

export interface SelfControlFocusZone {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  radiusMeters: number;
  mode: 'deep_work' | 'night_curfew';
  insideNow: boolean;
}

export interface SelfControlGeoStatus {
  hasFix: boolean;
  currentLat: number;
  currentLng: number;
  accuracyM: number;
  distanceM: number;
  insideZone: boolean;
  dwellSeconds: number;
  requiredDwellSec: number;
  mockDetected: boolean;
  mockReason: string;
  provider: string;
  updatedAt: number;
}

export interface SelfControlState {
  selfControlEnabled: boolean;
  pactSealed: boolean;
  pactSealedAtMs: number;
  canWeakenNow: boolean;
  unlockSessionUntilMs: number;
  hasUnlockZone: boolean;
  unlockZoneLat: number;
  unlockZoneLng: number;
  unlockZoneRadiusM: number;
  unlockZoneLabel: string;
  unlockDwellSec: number;
  coolingOffHours: number;
  coolingOffRequestedAtMs: number;
  coolingOffMatured: boolean;
  hasPartnerCode: boolean;
  hasQrSecret: boolean;
  partnerAlertTopic: string;
  clockTamperDetected: boolean;
  geoStatus?: SelfControlGeoStatus;
  vpnConsented?: boolean;
  dnsVpnEnabled: boolean;
  dnsVpnRunning: boolean;
  dnsCategories: string[];
  dnsForceSafeSearch: boolean;
  dnsCoupleAppWeb: boolean;
  dnsBlacklist: string[];
  dnsWhitelist: string[];
  dnsBlockedKeywords: string[];
  dnsBlockedTodayCount: number;
  recentDnsLogs: DnsLogEntry[];
  feedKillerTargets: string[];
  blockedAppPackages: string[];
  sessionQuotas: SelfControlSessionQuota[];
  maxDailyOpens: Record<string, number>;
  todayOpens: Record<string, number>;
  frictionPackages: string[];
  frictionDelaySec: number;
  nuclearDetoxUntilMs: number;
  nuclearWhitelistPackages: string[];
  bedtimeEnabled: boolean;
  bedtimeStartMin: number;
  bedtimeEndMin: number;
  bedtimeActiveNow: boolean;
  windDownEnabled: boolean;
  windDownMinutesBefore: number;
  windDownActiveNow: boolean;
  bedDetectorEnabled: boolean;
  quarantineNewApps: boolean;
  quarantinedPackages: string[];
  blockBypassApps: boolean;
  weeklySchedules: SelfControlScheduleSlot[];
  activeScheduleName: string | null;
  focusGeofences: SelfControlFocusZone[];
  activeFocusZoneName: string | null;
  earnStepsTarget: number;
  earnStepsRewardMin: number;
  stepsToday: number;
  earnedBonusMinutesToday: number;
  morningStepsRequired: number;
  morningChallengePending: boolean;
  streakStartMs: number;
  streakDays: number;
  reclaimedMinutesTotal: number;
  abortedFrictionOpens: number;
  totalBlockAttempts: number;
  weaknessHeatmap: number[];
  message?: string;
}

export interface NativeAuditEntry {
  timestamp: number;
  level: 'info' | 'warn' | 'security';
  message: string;
}

export interface NativePortalState {
  onboardingCompleted: boolean;
  serviceRunning: boolean;
  portalState: 'stopped' | 'standby' | 'streaming' | 'locked';
  pairingCode: string;
  deviceId: string;
  deviceName: string;
  deviceManufacturer?: string;
  manufacturerTip?: string;
  oemBatterySetupDone?: boolean;
  paired: boolean;
  pairedTokenId: string | null;
  sasCode: string | null;
  sasSymbols: string | null;
  mqttConnected: boolean;
  activeBroker: string;
  batteryLevel: number;
  isCharging: boolean;
  cameraFacing: CameraFacingMode;
  mediaMode: MediaSourceMode;
  micEnabled: boolean;
  intercomActive: boolean;
  gpsTrackerState?: GpsTrackerState;
  gpsPointsCount?: number;
  gpsTodayPointsCount?: number;
  gpsLastFixTs?: number;
  hardwareKeystoreReady?: boolean;
  pfsEnabled?: boolean;
  adminProtectionEnabled?: boolean;
  hasAdminPin?: boolean;
  deviceAdminActive?: boolean;
  activeAppLocksCount?: number;
  screenPausedUntilMs?: number;
  parentFreeModeUntilMs?: number;
  curfewEnabled?: boolean;
  lostModeEnabled?: boolean;
  blockSettingsAndStore?: boolean;
  schoolModeUntilMs?: number;
  securityAlertsCount?: number;
  aiBlurFaces?: boolean;
  aiBlurNsfw?: boolean;
  aiNsfwStrict?: boolean;
  aiShieldRunning?: boolean;
  aiShieldAutonomous?: boolean;
  timelineCaptureEnabled?: boolean;
  timelineRunning?: boolean;
  parentManaged?: boolean;
  selfControlEnabled?: boolean;
  pactSealed?: boolean;
  dnsVpnRunning?: boolean;
  parentSubscribedTopicsCount?: number;
  parentPushConnected?: boolean;
  childAlertTopic?: string;
  unpairRequestPending?: boolean;
  unpairRequestedAt?: number;
  pairStatus?: 'idle' | 'pairing' | 'paired' | 'timeout' | 'error';
  autoStartOnBoot: boolean;
  canInstallUpdates?: boolean;
  appVersionName?: string;
  failedAttempts: number;
  lockoutRemainingMs: number;
  permissions: NativePermissionStatus;
  globalShares: GlobalShareSettings;
  logs: NativeAuditEntry[];
  accessProfiles: AccessProfile[];
  activeViewerName: string | null;
  activeViewerRole: AccessProfileRole | null;
  activeViewerExpiresAt: number | null;
}
