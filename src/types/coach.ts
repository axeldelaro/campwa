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

export interface CoachScheduledPingItem {
  id: string;
  triggerAt: number;
  promptText: string;
  kind: string;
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
  presenceStatus?: string;
  voiceStyle?: CoachVoiceStyle;
  customBio?: string;
  grudgeActive?: boolean;
  softSpotActive?: boolean;
  awaitingJustification?: boolean;
  moodReason: string;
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
  apiCallsToday: number;

  pendingNegotiatePkg: string;
  pendingNegotiateAppName: string;

  photoBankFolderPath: string;
  photoBankAutoEnabled: boolean;
  photoBankMinSec: number;
  photoBankMaxSec: number;
  photoBankCount: number;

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
  baseStrictness: number;
  moodVolatility: number;
  monthlySalary: number;
  currencyLabel: string;
  commitmentDays: number;
  emergencyPin: string;
  geminiApiKey?: string;
  groqApiKey?: string;
  avatarDataUrl?: string;
  managedPackages: string[];
  blockedCategories: string[];
  dnsCategories: string[];
  quarantineNewApps: boolean;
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
  folders: FolderBrowserEntry[];
}
