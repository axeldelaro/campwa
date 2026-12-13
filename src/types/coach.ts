export type CoachMoodState = 'SATISFAITE' | 'VIGILANTE' | 'SEVERITE' | 'INFLEXIBLE';
export type CoachVoiceStyle = 'direct' | 'teasing' | 'mentor';

export interface CoachMessageItem {
  id: string;
  timestamp: number;
  sender: 'coach' | 'user' | 'system';
  body: string;
  moodState: CoachMoodState;
  engineSource: string;
  actions: string[];
  quoteId?: string | null;
  challengeId?: string | null;
  reaction?: string | null;
  readAt?: number;
  contractId?: string | null;
  imageThumb?: string | null;
  proofStatus?: 'pending' | 'approved' | 'rejected' | null;
  speakerId?: string | null;
  speakerName?: string | null;
  choices?: string[];
  voiceNoteText?: string | null;
  isRetracted?: boolean;
  mediaPath?: string | null;
  mediaType?: 'photo' | 'video' | null;
}

export type GirlfriendPersonality = 'caline' | 'taquine' | 'romantique' | 'complice';

export interface GalleryMediaItem {
  path: string;
  name: string;
  folderName: string;
  isVideo: boolean;
  thumbDataUrl: string;
  durationSec: number;
  lastModified: number;
}

export interface GalleryPageResult {
  totalCount: number;
  photoCount: number;
  videoCount: number;
  hasMore: boolean;
  items: GalleryMediaItem[];
}

export interface GirlfriendSlideshowItem {
  id: string;
  name: string;
  sourceMode: 'folder' | 'selection';
  folderPath: string;
  mediaPaths: string[];
  slideIntervalSec: number;
  durationSec: number; // 0 = unlimited
  shuffle: boolean;
  includeVideos: boolean;
  withAudio: boolean;
  captions: string[];
  autoCaptions: boolean;
  createdAt: number;
  itemCount: number;
  coverThumb?: string | null;
}

export interface GirlfriendAppRuleItem {
  id: string;
  packageName: string; // exact packageName OR "__any_social__"
  appName: string;
  enabled: boolean;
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
  slideshowId: string;
  overlayDurationSec: number; // 0 = unlimited
  cooldownMin: number;
  customMessage: string;
  scheduleStartMin: number;
  scheduleEndMin: number;
  lastTriggeredAt: number;
  triggerCountToday: number;
}

export interface GirlfriendSubfolderItem {
  name: string;
  path: string;
}

export interface InstalledAppEntry {
  packageName: string;
  appName: string;
}

export interface CoachCouncilMemberItem {
  id: string;
  name: string;
  roleKey: 'strategist' | 'psychologist' | 'financier' | 'wellness' | 'mentor';
  roleLabel: string;
  strictness: number;
  voiceStyle: CoachVoiceStyle;
  personalityNote: string;
  isLead: boolean;
  enabled: boolean;
  avatarDataUrl: string | null;
}

export interface CoachQuarantinedMediaItem {
  id: string;
  timestamp: number;
  fileName: string;
  mediaType: 'photo' | 'video';
  reason: string;
  quarantinedBy: string;
  releaseAt: number;
}

export interface CoachTimeDebtItem {
  id: string;
  triggerAt: number;
  durationMin: number;
  reason: string;
  status: string;
}

export interface CoachContractItem {
  id: string;
  timestamp: number;
  title: string;
  description: string;
  ruleKind: string;
  durationHours: number;
  startedAt: number;
  expiresAt: number;
  rewardCredits: number;
  rewardDiscountPct: number;
  penaltyCredits: number;
  status: 'proposed' | 'active' | 'completed' | 'broken' | 'declined';
  breaches: number;
}

export interface CoachWeeklyReportItem {
  id: string;
  weekKey: string;
  timestamp: number;
  score20: number;
  totalScreenMin: number;
  avgDailyMin: number;
  slipsCount: number;
  contractsWon: number;
  weakestHour: number;
  summary: string;
  strategyNextWeek: string;
}

export interface CoachLongMemoryItem {
  id: number;
  timestamp: number;
  category: string;
  fact: string;
  importance: number;
  reinforcements: number;
}

export interface CoachShieldedNotifItem {
  id: number;
  timestamp: number;
  packageName: string;
  appName: string;
  title: string;
  text: string;
  delivered: boolean;
}

export interface CoachShopItem {
  id: string;
  title: string;
  description: string;
  price: number;
  redeemedCount: number;
  lastRedeemedAt: number;
}

export interface CoachQuoteItem {
  id: string;
  timestamp: number;
  expiresAt: number;
  kind: string;
  targetPkg: string;
  targetName: string;
  durationMin: number;
  price: number;
  effectivePrice?: number;
  quoteMode?: 'standard' | 'escalating' | 'time_debt';
  debtLockMin?: number;
  debtStartHour?: number;
  status: 'pending' | 'accepted' | 'declined' | 'expired';
}

export interface CoachChallengeItem {
  id: string;
  timestamp: number;
  expiresAt: number;
  title: string;
  description: string;
  category: string;
  durationMin: number;
  rewardCredits: number;
  status: 'proposed' | 'active' | 'completed' | 'failed';
  startedAt: number;
  verifyMode: string;
}

export interface CoachPassItem {
  id: string;
  targetPkg: string;
  targetName: string;
  grantedAt: number;
  expiresAt: number;
}

export interface CoachTransactionItem {
  id: string;
  timestamp: number;
  kind: string;
  amount: number;
  balanceAfter: number;
  title: string;
  detail: string;
}

export interface CoachAppLockItem {
  packageName: string;
  appName: string;
  blockedUntilMs: number;
}

export interface CoachAppQuotaItem {
  packageName: string;
  appName: string;
  dailyLimitMinutes: number;
  usedMinutes: number;
}

export interface CoachUsageItem {
  packageName: string;
  appName: string;
  usedMinutes: number;
}

export interface CoachScheduleItem {
  id: string;
  name: string;
  startMin: number;
  endMin: number;
  daysMask: number;
  enabled: boolean;
}

export interface CoachRuleItem {
  id: string;
  timestamp: number;
  text: string;
  violations: number;
}

export interface CoachAppProfileItem {
  packageName: string;
  appName: string;
  category: string;
  opensToday: number;
  todaySec: number;
  addictionScore: number;
  controlTier: string;
  controlTierLabel: string;
  disabledUntilMs: number;
  disabledReason: string;
  disabledBy: string;
  maxDailyOpens: number;
  maxSessionMin: number;
  peakHour: number;
  topEscapeAppName: string;
}

export interface CoachPromiseItem {
  id: string;
  verbatimQuote: string;
  clockLabel: string;
  targetName: string;
  deadlineAt: number;
  status: 'active' | 'broken' | 'kept' | string;
}

export interface CoachExcuseStatItem {
  labelFr: string;
  count: number;
}

export interface CoachScheduledPingItem {
  id: string;
  triggerAt: number;
  promptText: string;
  kind: string;
}

export interface CoachRestrictionClimate {
  leniency: number;
  stance: 'relaxed' | 'fair' | 'firm' | 'severe' | string;
  stanceLabel: string;
  jokersLeft: number;
  jokersMax: number;
  hardBudgetLeft: number;
  hardBudgetMax: number;
  freeBrowseSec: number;
  graceSec: number;
  hardActionsToday: number;
}

export interface CoachState {
  coachEnabled: boolean;
  coachName: string;
  userName: string;
  hasAvatar: boolean;
  avatarDataUrl: string | null;
  baseStrictness: number;
  moodVolatility: number;
  moodScore: number;
  moodState: CoachMoodState;
  moodLabel: string;
  postureLabel?: string;
  isCoachTyping?: boolean;
  isCouncilDeliberating?: boolean;
  presenceStatus?: string;
  voiceStyle?: CoachVoiceStyle;
  customBio?: string;
  grudgeActive?: boolean;
  softSpotActive?: boolean;
  awaitingJustification?: boolean;
  moodReason: string;
  restrictionClimate?: CoachRestrictionClimate;
  trustScore: number;
  trustLabel: string;
  proactivityLevel: number;
  manipulationCountToday: number;
  disciplineXp: number;
  rankName: string;
  nextRankXp: number;
  wagersWon: number;
  wagersLost: number;
  escalationLevelToday: number;
  ritualMorningDone: boolean;
  ritualFocusDone: boolean;
  ritualEveningDone: boolean;
  savingsLockedUntilMs: number;
  loyaltyDiscountPct: number;
  loyaltyDiscountUntilMs: number;
  budgetSpentPct: number;
  budgetMonthPct: number;
  budgetHealth: string;
  geminiCooldownSec: number;
  groqCooldownSec: number;
  todayTotalMinutes: number;
  avg7DayMinutes: number;
  deltaVsAvgPct: number;
  pickupsToday: number;
  dailyPickupLimit: number;
  continuousSessionLimitMin: number;
  reelsSwipesToday: number;
  pendingCheckinQuestion: string;
  pendingCheckinDeadlineMs: number;
  rules: CoachRuleItem[];
  upcomingPings: CoachScheduledPingItem[];
  commitmentDays: number;
  commitmentStartMs: number;
  commitmentEndMs: number;

  monthlySalary: number;
  currencyLabel: string;
  balance: number;
  savingsBalance: number;
  pendingAdvanceDebt: number;
  nextPaydayMs: number;
  spendingFreezeUntilMs: number;
  priceMultiplier: number;
  basePass15Price: number;
  streakDays: number;
  blockedAttemptsToday: number;
  dailyChallengeEarnedToday: number;
  dailyChallengeEarnCap: number;

  hasGeminiKey: boolean;
  hasGroqKey: boolean;
  preferredProvider: 'auto' | 'gemini' | 'groq' | 'offline';
  lastEngineUsed: string;
  lastLlmStatus?: string;
  lastActionLog?: string[];
  liveWatchdogActive?: boolean;
  liveWatchedAppName?: string;
  liveAwaySeconds?: number;
  lastDirectorMove?: string;
  armedTrapsCount?: number;
  appProfiles?: CoachAppProfileItem[];
  promises?: CoachPromiseItem[];
  excuseStats?: CoachExcuseStatItem[];
  activeArcLabel?: string;
  liveScreenContext?: string;
  apiCallsToday: number;

  pendingNegotiatePkg: string;
  pendingNegotiateAppName: string;

  photoBankFolderPath: string;
  photoBankAutoEnabled: boolean;
  photoBankMinSec: number;
  photoBankMaxSec: number;
  photoBankCount: number;
  photoBankVideoCount?: number;
  photoBankVideosEnabled?: boolean;
  photoBankVideoAudioEnabled?: boolean;
  mediaDropFrequency?: number;
  floatingPresenceEnabled?: boolean;
  floatingPresenceFreq?: number;
  blockYoutubeShorts?: boolean;
  blockInstagramReels?: boolean;
  blockSnapSpotlight?: boolean;
  coachBlockedKeywords?: string[];
  surgicalKillsToday?: number;
  notifShieldEnabled?: boolean;
  notifShieldConnected?: boolean;
  shieldedUndeliveredCount?: number;
  wallpaperAutoMode?: 'off' | 'daily' | 'mood';
  wallpaperTarget?: 'both' | 'home' | 'lock';
  chatTheme?: 'clean' | 'obsidian' | 'portrait_blur' | 'folder_blur' | 'velvet';
  stepsToday?: number;
  dailyStepGoal?: number;
  morningRoutineEnabled?: boolean;
  morningRoutinePending?: boolean;
  procrastinationTaxEnabled?: boolean;
  weakestHour?: number | null;
  peakFocusHour?: number | null;
  contracts?: CoachContractItem[];
  weeklyReports?: CoachWeeklyReportItem[];
  longMemories?: CoachLongMemoryItem[];
  shieldedNotifs?: CoachShieldedNotifItem[];
  shopItems?: CoachShopItem[];
  councilEnabled?: boolean;
  councilMembers?: CoachCouncilMemberItem[];
  pausedByEmergencyPin?: boolean;
  hasExistingSetup?: boolean;
  emergencyPauseCount?: number;
  screenTintMode?: 'off' | 'dim_gray' | 'amber_night';
  screenTintAutoEnabled?: boolean;
  nightMotionGuardEnabled?: boolean;
  heatmapAutoShieldEnabled?: boolean;
  weeklyRentEnabled?: boolean;
  weeklyRentAmount?: number;
  austerityModeActive?: boolean;
  simulatedCallsEnabled?: boolean;
  mediaQuarantineAutoAllowed?: boolean;
  quarantinedMedia?: CoachQuarantinedMediaItem[];
  timeDebts?: CoachTimeDebtItem[];
  quickSettingsGuardEnabled?: boolean;
  schoolModeUntilMs?: number;
  readOnlyUntilMs?: number;
  nuclearDetoxUntilMs?: number;
  quarantineNewApps?: boolean;
  incognitoBlockEnabled?: boolean;

  // V43 Control Suite (#3, #7, #12, #14, #15, #17, #18)
  sedentaryGuardEnabled?: boolean;
  sedentaryScreenMin?: number;
  sedentaryRequiredSteps?: number;
  sedentaryLockActive?: boolean;
  sedentaryStepsDone?: number;
  scrollQuotaEnabled?: boolean;
  scrollQuotaLimit?: number;
  scrollQuotaCooldownMin?: number;
  scrollSwipesToday?: number;
  scrollSessionMax?: number;
  dripFeedEnabled?: boolean;
  dripSliceMin?: number;
  dripIntervalMin?: number;
  dripRemainingSec?: number;
  dripNextWindowAtMs?: number;
  volumeCapEnabled?: boolean;
  volumeCapPct?: number;
  volumeCapOnlyDistractions?: boolean;
  autoKillMediaOnOrder?: boolean;
  frictionGateEnabled?: boolean;
  frictionGateSec?: number;
  frictionGateRequireReason?: boolean;
  frictionResistedToday?: number;
  pickupGuardEnabled?: boolean;
  maxPickupsPerHour?: number;
  pickupCooldownMin?: number;
  pickupsThisHour?: number;
  pickupCooldownUntilMs?: number;

  // V44 Live Screen Takeover ("TeamViewer IA")
  liveTakeoverEnabled?: boolean;
  liveTakeoverProactive?: boolean;
  liveTakeoverFrequency?: number;
  liveTakeoverVisionEnabled?: boolean;
  liveTakeoverAllowTyping?: boolean;
  liveTakeoverVoiceEnabled?: boolean;
  liveTakeoverRunning?: boolean;
  liveTakeoverCountToday?: number;
  lastLiveTakeoverSummary?: string;
  canCaptureScreenLive?: boolean;

  managedPackages: string[];
  blockedCategories: string[];
  dnsCategories: string[];
  dnsBlacklist: string[];
  dnsVpnEnabled: boolean;
  globalDailyLimitMinutes: number;
  screenPausedUntilMs: number;
  curfewEnabled: boolean;
  curfewStartMin: number;
  curfewEndMin: number;

  gfPersonality?: GirlfriendPersonality | string;
  gfProactiveMessagesEnabled?: boolean;
  gfProactiveMediaEnabled?: boolean;
  gfSpontaneousOverlayEnabled?: boolean;
  hasFixedDefaultGeminiKey?: boolean;
  activeOverlayShowing?: boolean;
  activeOverlaySummary?: string;
  activeOverlayUntilMs?: number;
  activeOverlayUnlimited?: boolean;

  slideshows?: GirlfriendSlideshowItem[];
  appUsageRules?: GirlfriendAppRuleItem[];
  subfolders?: GirlfriendSubfolderItem[];
  gfFocusUntilMs?: number;
  gfFocusApps?: string[];
  gfFocusSlideshowId?: string;
  gfAutoDiapoEnabled?: boolean;
  gfAutoDiapoIntervalMin?: number;
  gfAutoDiapoSlideshowId?: string;
  gfAutoDiapoDurationSec?: number;

  messages: CoachMessageItem[];
  quotes: CoachQuoteItem[];
  challenges: CoachChallengeItem[];
  activePasses: CoachPassItem[];
  transactions: CoachTransactionItem[];
  activeLocks: CoachAppLockItem[];
  appQuotas: CoachAppQuotaItem[];
  topUsageToday: CoachUsageItem[];
  schedules: CoachScheduleItem[];
  memories: string[];
}

export interface CoachSetupPayload {
  coachName: string;
  userName: string;
  gfPersonality?: GirlfriendPersonality | string;
  baseStrictness?: number;
  moodVolatility?: number;
  monthlySalary?: number;
  currencyLabel?: string;
  commitmentDays?: number;
  emergencyPin?: string;
  geminiApiKey?: string;
  groqApiKey?: string;
  avatarDataUrl?: string;
  managedPackages?: string[];
  blockedCategories?: string[];
  dnsCategories?: string[];
  quarantineNewApps?: boolean;
  photoBankFolderPath?: string;
  photoBankAutoEnabled?: boolean;
  photoBankMinSec?: number;
  photoBankMaxSec?: number;
  proactivityLevel?: number;
  enableDefaultNightCurfew?: boolean;
  enableReelsGuard?: boolean;
  voiceStyle?: CoachVoiceStyle;
  customBio?: string;
}

export interface FolderBrowserEntry {
  name: string;
  path: string;
  isHidden: boolean;
  hasChildren: boolean;
}

export interface FolderBrowseResult {
  currentPath: string;
  parentPath: string | null;
  rootPath: string;
  photoCountRecursive: number;
  videoCountRecursive?: number;
  folders: FolderBrowserEntry[];
}
