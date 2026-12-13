import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core';
import type { CoachSetupPayload, CoachState, FolderBrowseResult, GalleryPageResult, InstalledAppEntry } from '../types/coach';
import type {
  AccessProfileInput,
  DataScreenTimeMsg,
  GpsTrackingMode,
  NativePermissionStatus,
  NativePortalState,
  SelfControlState,
} from '../types/sentinel';

export interface SentinelNativePluginContract {
  getPortalState(): Promise<NativePortalState>;
  requestAllPermissions(): Promise<NativePermissionStatus>;
  requestBatteryExemption(): Promise<{ batteryOptimizationIgnored: boolean }>;
  openManufacturerBatterySettings(): Promise<NativePortalState>;
  requestLocationPermission(): Promise<NativePortalState>;
  requestBackgroundLocationPermission(): Promise<NativePortalState>;
  requestSmsPermission(): Promise<NativePortalState>;
  requestCallLogPermission(): Promise<NativePortalState>;
  requestCallScreeningRole(): Promise<NativePortalState>;
  requestNotificationListenerPermission(): Promise<NativePortalState>;
  requestWriteSettingsPermission(): Promise<NativePortalState>;
  openAppPermissionsSettings(): Promise<NativePortalState>;
  requestGalleryPermission(): Promise<NativePortalState>;
  requestStorageManagePermission(): Promise<NativePortalState>;
  requestUsageAccessPermission(): Promise<NativePortalState>;
  requestOverlayPermission(): Promise<NativePortalState>;
  requestAccessibilityPermission(): Promise<NativePortalState>;
  requestDeviceAdmin(): Promise<NativePortalState>;
  pairWithParentCode(options: { code: string }): Promise<NativePortalState>;
  requestParentUnpair(): Promise<NativePortalState>;
  unpairFromParent(options: { pin: string }): Promise<NativePortalState>;
  activateTimedFreeMode(options: { code: string; durationMinutes: number }): Promise<NativePortalState>;
  emergencyLocalExit(options: { code: string }): Promise<NativePortalState>;
  getLocalDashboardData(): Promise<DataScreenTimeMsg>;
  submitChildChangeRequest(options: {
    targetKey: string;
    label: string;
    requestedMinutes?: number;
  }): Promise<NativePortalState>;
  configureParentPhoneNotifications(options: {
    childCode?: string;
    familyKey?: string;
    clear?: boolean;
    test?: boolean;
  }): Promise<NativePortalState>;
  setAiShieldSettings(options: {
    blurFaces?: boolean;
    blurNsfw?: boolean;
    nsfwStrict?: boolean;
  }): Promise<NativePortalState>;
  clearLocationHistory(): Promise<NativePortalState>;
  requestScreenSharePermission(): Promise<NativePortalState>;
  revokeScreenSharePermission(): Promise<NativePortalState>;
  setGlobalShareSettings(options: {
    allowScreenShare?: boolean;
    allowContacts?: boolean;
    allowLocation?: boolean;
    allowLocationHistory?: boolean;
    gpsTrackingMode?: GpsTrackingMode;
    allowDeviceInfo?: boolean;
    allowIntercom?: boolean;
    allowSmsRelay?: boolean;
    allowDeviceControl?: boolean;
    allowGallery?: boolean;
  }): Promise<NativePortalState>;
  completeOnboardingAndStart(options: { autoStartOnBoot: boolean }): Promise<NativePortalState>;
  startPortalService(): Promise<NativePortalState>;
  stopPortalService(options?: { adminPin?: string }): Promise<NativePortalState>;
  enableAdminProtection(options: { pin: string }): Promise<NativePortalState>;
  verifyAdminPin(options: { pin: string }): Promise<{ valid: boolean }>;
  disableAdminProtection(options: { pin: string }): Promise<NativePortalState>;
  updateAdminPin(options: { currentPin: string; newPin: string }): Promise<NativePortalState>;
  regeneratePairingCode(): Promise<NativePortalState>;
  resetPairedController(): Promise<NativePortalState>;
  setAutoStartOnBoot(options: { enabled: boolean }): Promise<NativePortalState>;
  upsertAccessProfile(options: AccessProfileInput): Promise<NativePortalState>;
  toggleAccessProfile(options: { id: string; enabled: boolean }): Promise<NativePortalState>;
  deleteAccessProfile(options: { id: string }): Promise<NativePortalState>;
  kickActiveViewer(): Promise<NativePortalState>;
  getSelfControlState(): Promise<SelfControlState>;
  updateSelfControlConfig(config: Record<string, unknown>): Promise<SelfControlState>;
  sealSelfControlPact(options: {
    latitude: number;
    longitude: number;
    radiusMeters: number;
    label: string;
    dwellSeconds: number;
    coolingOffHours?: number;
    partnerCode?: string;
    qrSecret?: string;
    partnerAlertTopic?: string;
  }): Promise<SelfControlState>;
  unsealSelfControlPact(): Promise<SelfControlState>;
  startGeoUnlockWatch(): Promise<SelfControlState>;
  stopGeoUnlockWatch(): Promise<SelfControlState>;
  requestCoolingOffUnlock(): Promise<SelfControlState>;
  cancelCoolingOffUnlock(): Promise<SelfControlState>;
  unlockWithPartnerCode(options: { code: string }): Promise<SelfControlState>;
  unlockWithQrSecret(options: { secret: string }): Promise<SelfControlState>;
  applySelfControlPreset(options: { presetId: string }): Promise<SelfControlState>;
  startNuclearDetox(options: { hours: number }): Promise<SelfControlState>;
  stopNuclearDetox(): Promise<SelfControlState>;
  requestVpnPermission(): Promise<SelfControlState>;
  requestActivityRecognitionPermission(): Promise<NativePortalState>;
  getInstalledUserApps(): Promise<{ apps: Array<{ packageName: string; appName: string }> }>;
  getCoachState(): Promise<CoachState>;
  setupCoachContract(options: CoachSetupPayload): Promise<CoachState>;
  sendCoachMessage(options: { text: string }): Promise<CoachState>;
  acceptCoachQuote(options: { quoteId: string }): Promise<CoachState>;
  declineCoachQuote(options: { quoteId: string }): Promise<CoachState>;
  startCoachChallenge(options: { challengeId: string }): Promise<CoachState>;
  completeCoachChallenge(options: { challengeId: string }): Promise<CoachState>;
  coachDepositSavings(options: { amount: number }): Promise<CoachState>;
  coachWithdrawSavings(options: { amount: number }): Promise<CoachState>;
  updateCoachAvatar(options: { dataUrl: string; pin?: string }): Promise<CoachState>;
  updateCoachApiKeys(options: {
    geminiApiKey?: string;
    groqApiKey?: string;
    preferredProvider?: 'auto' | 'gemini' | 'groq' | 'offline';
    pin?: string;
  }): Promise<CoachState>;
  testCoachApiKey(options: { provider: 'gemini' | 'groq'; apiKey: string }): Promise<{ ok: boolean; message: string }>;
  clearPendingNegotiation(): Promise<{ ok: boolean }>;
  browseDeviceFolders(options?: { path?: string }): Promise<FolderBrowseResult>;
  updateCoachPhotoBank(options: {
    folderPath?: string;
    autoEnabled?: boolean;
    minSec?: number;
    maxSec?: number;
    videosEnabled?: boolean;
    videoAudioEnabled?: boolean;
    mediaDropFrequency?: number;
    pin?: string;
  }): Promise<CoachState>;
  updateCoachProactivity(options: {
    proactivityLevel?: number;
    dailyPickupLimit?: number;
    continuousSessionLimitMin?: number;
  }): Promise<CoachState>;
  updateCoachVoiceProfile(options: {
    voiceStyle?: 'direct' | 'teasing' | 'mentor';
    customBio?: string;
    coachName?: string;
    userName?: string;
  }): Promise<CoachState>;
  completeCoachRitual(options: { kind: 'morning' | 'focus' | 'evening' }): Promise<CoachState>;
  lockCoachSavingsVault(options: { days: number }): Promise<CoachState>;
  extendCoachCommitment(options: { days: number }): Promise<CoachState>;
  testCoachPhotoOrder(options?: { durationSec?: number }): Promise<CoachState>;
  testCoachVideoOrder(options?: { durationSec?: number }): Promise<CoachState>;
  testCoachFloatingPresence(options?: { message?: string }): Promise<CoachState>;
  captureCoachPhotoProof(options?: { caption?: string }): Promise<CoachState>;
  submitCoachPhotoProofDataUrl(options: { dataUrl: string; caption?: string }): Promise<CoachState>;
  proposeCoachContract(options: { ruleKind: string; durationHours?: number }): Promise<CoachState>;
  signCoachContract(options: { contractId: string }): Promise<CoachState>;
  declineCoachContract(options: { contractId: string }): Promise<CoachState>;
  generateCoachWeeklyReport(): Promise<CoachState>;
  deleteCoachLongMemory(options: { id: number }): Promise<CoachState>;
  updateCoachAdvancedControls(options: {
    photoBankVideosEnabled?: boolean;
    photoBankVideoAudioEnabled?: boolean;
    mediaDropFrequency?: number;
    floatingPresenceEnabled?: boolean;
    floatingPresenceFreq?: number;
    blockYoutubeShorts?: boolean;
    blockInstagramReels?: boolean;
    blockSnapSpotlight?: boolean;
    coachBlockedKeywords?: string[];
    notifShieldEnabled?: boolean;
    wallpaperAutoMode?: 'off' | 'daily' | 'mood';
    wallpaperTarget?: 'both' | 'home' | 'lock';
    chatTheme?: 'clean' | 'obsidian' | 'portrait_blur' | 'folder_blur' | 'velvet';
    dailyStepGoal?: number;
    morningRoutineEnabled?: boolean;
    procrastinationTaxEnabled?: boolean;
  }): Promise<CoachState>;
  applyCoachWallpaperNow(options?: { dataUrl?: string; target?: 'both' | 'home' | 'lock' }): Promise<CoachState>;
  requestNotificationShieldPermission(): Promise<NativePortalState>;
  deliverCoachNotifDigest(): Promise<CoachState>;
  clearCoachShieldedNotifs(): Promise<CoachState>;
  upsertCoachShopItem(options: { id?: string; title: string; description?: string; price: number }): Promise<CoachState>;
  deleteCoachShopItem(options: { id: string }): Promise<CoachState>;
  redeemCoachShopItem(options: { id: string }): Promise<CoachState>;
  completeMorningRoutineNow(): Promise<CoachState>;
  deactivateCoachWithPin(options: { pin: string }): Promise<CoachState>;
  resumeCoachAfterPause(): Promise<CoachState>;
  factoryResetCoachWithPin(options: { pin: string }): Promise<CoachState>;
  upsertCouncilMember(options: {
    id?: string;
    name: string;
    roleKey?: 'strategist' | 'psychologist' | 'financier' | 'wellness' | 'mentor';
    roleLabel?: string;
    strictness?: number;
    voiceStyle?: 'direct' | 'teasing' | 'mentor';
    personalityNote?: string;
    enabled?: boolean;
    pin?: string;
  }): Promise<CoachState>;
  deleteCouncilMember(options: { id: string; pin?: string }): Promise<CoachState>;
  updateCouncilMemberAvatar(options: { memberId: string; dataUrl: string; pin?: string }): Promise<CoachState>;
  testCoachSimulatedCall(options?: { callerId?: string }): Promise<CoachState>;
  testCoachScreenFreeze(options?: { durationSec?: number }): Promise<CoachState>;
  quarantineCoachMediaNow(options?: { count?: number; durationHours?: number }): Promise<CoachState>;
  releaseCoachQuarantinedMedia(options?: { pin?: string }): Promise<CoachState>;
  updateCoachV42Settings(options: {
    councilEnabled?: boolean;
    screenTintMode?: 'off' | 'dim_gray' | 'amber_night';
    screenTintAutoEnabled?: boolean;
    nightMotionGuardEnabled?: boolean;
    heatmapAutoShieldEnabled?: boolean;
    weeklyRentEnabled?: boolean;
    weeklyRentAmount?: number;
    simulatedCallsEnabled?: boolean;
    mediaQuarantineAutoAllowed?: boolean;
    quickSettingsGuardEnabled?: boolean;
    quarantineNewApps?: boolean;
    incognitoBlockEnabled?: boolean;
    startExamModeMin?: number;
    freezeScreenSec?: number;
    startNuclearDetoxHours?: number;
  }): Promise<CoachState>;
  updateCoachV43Controls(options: {
    sedentaryGuardEnabled?: boolean;
    sedentaryScreenMin?: number;
    sedentaryRequiredSteps?: number;
    triggerSedentaryBreakSteps?: number;
    clearSedentaryLockNow?: boolean;
    scrollQuotaEnabled?: boolean;
    scrollQuotaLimit?: number;
    scrollQuotaCooldownMin?: number;
    dripFeedEnabled?: boolean;
    dripSliceMin?: number;
    dripIntervalMin?: number;
    volumeCapEnabled?: boolean;
    volumeCapPct?: number;
    volumeCapOnlyDistractions?: boolean;
    autoKillMediaOnOrder?: boolean;
    frictionGateEnabled?: boolean;
    frictionGateSec?: number;
    frictionGateRequireReason?: boolean;
    pickupGuardEnabled?: boolean;
    maxPickupsPerHour?: number;
    dailyPickupLimit?: number;
    pickupCooldownMin?: number;
    clearPickupCooldownNow?: boolean;
  }): Promise<CoachState>;
  killCoachMediaNow(): Promise<CoachState>;
  updateCoachLiveTakeoverSettings(options: {
    liveTakeoverEnabled?: boolean;
    liveTakeoverProactive?: boolean;
    liveTakeoverFrequency?: number;
    liveTakeoverVisionEnabled?: boolean;
    liveTakeoverAllowTyping?: boolean;
    liveTakeoverVoiceEnabled?: boolean;
  }): Promise<CoachState>;
  triggerCoachLiveTakeoverNow(options?: {
    mode?: 'audit_screen' | 'inspect_and_close' | 'write_note' | 'free_pilot';
    goal?: string;
    noteText?: string;
    delaySec?: number;
  }): Promise<CoachState>;
  abortCoachLiveTakeoverNow(): Promise<CoachState>;
  playCoachVoiceNote(options: { text: string; speakerId?: string; speakerName?: string }): Promise<{ ok: boolean }>;
  stopCoachVoiceNote(): Promise<{ ok: boolean }>;
  testCoachWhisper(): Promise<{ ok: boolean }>;
  testCoachInteractiveTaunt(): Promise<{ ok: boolean }>;
  testCoachAppDisableDemo(): Promise<{ ok: boolean }>;
  listCoachMediaGallery(options?: {
    offset?: number;
    limit?: number;
    filter?: 'all' | 'photo' | 'video';
  }): Promise<GalleryPageResult>;
  launchMediaOverlay(options: {
    filePath?: string;
    mediaType?: 'photo' | 'video' | 'slideshow';
    durationSec: number;
    withAudio?: boolean;
    slideIntervalSec?: number;
    caption?: string;
  }): Promise<{
    ok: boolean;
    detail?: string;
    activeOverlayShowing?: boolean;
    activeOverlaySummary?: string;
    activeOverlayUntilMs?: number;
    activeOverlayUnlimited?: boolean;
  }>;
  dismissMediaOverlay(): Promise<{ ok: boolean }>;
  sendUserGalleryPhoto(options: { dataUrl: string; caption?: string }): Promise<CoachState>;
  updateGirlfriendProfile(options: {
    coachName?: string;
    userName?: string;
    gfPersonality?: string;
    chatTheme?: string;
    gfProactiveMessagesEnabled?: boolean;
    gfProactiveMediaEnabled?: boolean;
    gfSpontaneousOverlayEnabled?: boolean;
  }): Promise<CoachState>;
  clearCoachConversation(): Promise<CoachState>;
  saveGirlfriendSlideshow(options: {
    id?: string;
    name: string;
    sourceMode: 'folder' | 'selection';
    folderPath?: string;
    mediaPaths?: string[];
    slideIntervalSec?: number;
    durationSec?: number;
    shuffle?: boolean;
    includeVideos?: boolean;
    withAudio?: boolean;
    captions?: string[];
    autoCaptions?: boolean;
  }): Promise<CoachState>;
  deleteGirlfriendSlideshow(options: { id: string }): Promise<CoachState>;
  launchGirlfriendSlideshow(options: { id: string; durationSec?: number }): Promise<{ ok: boolean; detail?: string }>;
  saveGirlfriendAppRule(options: {
    id?: string;
    packageName: string;
    appName: string;
    enabled?: boolean;
    triggerKind: 'on_open' | 'session_minutes' | 'daily_minutes' | 'scroll_count';
    thresholdValue: number;
    actionKind:
      | 'slideshow'
      | 'overlay_photo'
      | 'overlay_video'
      | 'floating_bubble'
      | 'voice_call'
      | 'chat_message'
      | 'gentle_pause';
    slideshowId?: string;
    overlayDurationSec?: number;
    cooldownMin?: number;
    customMessage?: string;
    scheduleStartMin?: number;
    scheduleEndMin?: number;
  }): Promise<CoachState>;
  deleteGirlfriendAppRule(options: { id: string }): Promise<CoachState>;
  toggleGirlfriendAppRule(options: { id: string; enabled: boolean }): Promise<CoachState>;
  applyGirlfriendPresetRoutine(options: {
    presetKey: 'tiktok_jalouse' | 'anti_scroll_reels' | 'soiree_douce';
  }): Promise<CoachState>;
  startGirlfriendFocus(options: {
    durationMin: number;
    apps?: string[];
    slideshowId?: string;
  }): Promise<CoachState>;
  stopGirlfriendFocus(): Promise<CoachState>;
  updateAutoDiapoSettings(options: {
    enabled?: boolean;
    intervalMin?: number;
    slideshowId?: string;
    durationSec?: number;
  }): Promise<CoachState>;
  listInstalledAppsSimple(): Promise<{ apps: InstalledAppEntry[] }>;
  addListener(
    eventName: 'portalStateChanged',
    listenerFunc: (state: NativePortalState) => void
  ): Promise<PluginListenerHandle>;
  addListener(
    eventName: 'selfControlStateChanged',
    listenerFunc: (state: SelfControlState) => void
  ): Promise<PluginListenerHandle>;
  addListener(
    eventName: 'coachStateChanged',
    listenerFunc: (state: CoachState) => void
  ): Promise<PluginListenerHandle>;
}

export const SentinelNative = registerPlugin<SentinelNativePluginContract>('SentinelNative');

export function isAndroidNativeApp(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}
