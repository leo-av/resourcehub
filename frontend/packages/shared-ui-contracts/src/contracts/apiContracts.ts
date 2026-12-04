export type OperationalScope =
  | 'PLATFORM'
  | 'AMB_01_CLIENT'
  | 'AMB_02_PROFESSIONAL'
  | 'AMB_03_MANAGEMENT'
  | 'EXTERNAL_CLIENT';

export type UserRole = 'AD' | 'MG' | 'EM' | 'US';
export type IdentityStatus = 'ACTIVE' | 'INACTIVE' | 'DELETED_GDPR';
export type ResourceNature = 'SPACE' | 'EQUIPMENT' | 'PERSON' | 'GENERIC_OBJECT' | 'CUSTOM';
export type ResourceStatus = 'AVAILABLE' | 'DISABLED';
export type ExceptionType = 'CLOSED' | 'CUSTOM_HOURS';
export type BlockOrigin = 'MANUAL' | 'MAINTENANCE' | 'SYSTEM' | 'CALENDAR';
export type ReservationStatus =
  | 'CONFIRMED'
  | 'PENDING'
  | 'CANCELLED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'COMPLETED'
  | 'NO_SHOW';
export type HistoryChangeType =
  | 'CREATED'
  | 'MODIFIED'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED'
  | 'COMPLETED'
  | 'NO_SHOW';
export type AuditOutcome = 'ACCEPTED' | 'REJECTED';
export type ActorType = 'USER' | 'PLATFORM_ADMIN' | 'EXTERNAL_CLIENT' | 'SYSTEM';

export interface TimeInterval {
  startAt: string;
  endAt: string;
}

export interface LocalAuthCommand {
  organizationId?: string;
  email: string;
  password: string;
}

export interface RefreshTokenCommand {
  organizationId?: string;
  refreshToken: string;
}

export interface LogoutCommand {
  accessToken: string;
  refreshToken?: string;
}

export interface AuthTokenBundle {
  tokenType: string;
  accessToken: string;
  accessExpiresAt: string;
  refreshToken: string;
  refreshExpiresAt: string;
  operationalScope: OperationalScope;
  organizationId: string;
  userId: string;
  role: UserRole;
}

export interface UserProfile {
  userId: string;
  organizationId: string;
  role: UserRole;
  status: IdentityStatus;
  operationalScope: OperationalScope;
  linkedPersonResourceId?: string;
}

export interface CreateConsoleUserCommand {
  role: UserRole;
  email: string;
  fullName: string;
  phone?: string;
  rawPassword: string;
  linkedPersonResourceId?: string;
}

export interface PatchConsoleUserCommand {
  role?: UserRole;
  status?: IdentityStatus;
  linkedPersonResourceId?: string;
  clearPersonLink?: boolean;
}

export interface UserManagement {
  id: string;
  role: UserRole;
  status: IdentityStatus;
  linkedPersonResourceId?: string;
  email: string;
  fullName: string;
  phone?: string;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string;
}

export interface CreateResourceTypeCommand {
  code: string;
  name: string;
  description?: string;
  nature: ResourceNature;
}

export interface ResourceType {
  id: string;
  code: string;
  name: string;
  description?: string;
  nature: ResourceNature;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateResourceCommand {
  resourceTypeId: string;
  code: string;
  name: string;
  description?: string;
  capacity: number;
  requiresApproval?: boolean;
  allowProfessionalApproval?: boolean;
  linkedUserId?: string;
  parentId?: string;
}

export interface PatchResourceStatusCommand {
  status: ResourceStatus;
}

export interface PatchResourceCommand {
  capacity?: number;
  status?: ResourceStatus;
  parentId?: string;
  clearParent?: boolean;
}

export interface CatalogResource {
  id: string;
  resourceTypeId: string;
  code: string;
  name: string;
  description?: string;
  status: ResourceStatus;
  capacity: number;
  requiresApproval: boolean;
  allowProfessionalApproval: boolean;
  parentId?: string;
  rootId: string;
  hierarchyPath: string;
  depth: number;
  linkedUserId?: string;
  createdAt: string;
  updatedAt: string;
}

export interface ResourceHierarchyFamily {
  target: CatalogResource;
  ancestors: CatalogResource[];
  descendants: CatalogResource[];
}

export interface WeeklyScheduleEntry {
  dayOfWeek: number;
  startLocalTime: string;
  endLocalTime: string;
  validFrom?: string;
  validUntil?: string;
}

export interface RecurringScheduleSlot {
  id: string;
  resourceId: string;
  dayOfWeek: number;
  startLocalTime: string;
  endLocalTime: string;
  validFrom?: string;
  validUntil?: string;
  createdAt: string;
}

export interface CreateCalendarExceptionCommand {
  exceptionDate: string;
  type: ExceptionType;
  startLocalTime?: string;
  endLocalTime?: string;
  reason?: string;
}

export interface CalendarException {
  id: string;
  resourceId: string;
  exceptionDate: string;
  type: ExceptionType;
  startAt?: string;
  endAt?: string;
  reason?: string;
  createdByUserId: string;
  createdAt: string;
}

export interface CreateTemporalBlockCommand {
  origin: BlockOrigin;
  startAt: string;
  endAt: string;
  forcedConfirmation: boolean;
  externalCalendarEventId?: string;
  reason?: string;
}

export interface PreviewTemporalBlockCommand {
  startAt: string;
  endAt: string;
}

export interface ConflictingReservationItem {
  reservationId: string;
  holderId: string;
  status: ReservationStatus;
  resourceId: string;
  startAt: string;
  endAt: string;
  requestedUnits: number;
}

export interface BlockConflictPreview {
  resourceId: string;
  startAt: string;
  endAt: string;
  conflictingCount: number;
  conflictingReservations: ConflictingReservationItem[];
  requiresForceConfirmation: boolean;
}

export interface TemporalBlock {
  id: string;
  resourceId: string;
  blockOrigin: BlockOrigin;
  startAt: string;
  endAt: string;
  forcedConfirmation: boolean;
  externalCalendarEventId?: string;
  reason?: string;
  active: boolean;
  createdByUserId: string;
  createdAt: string;
  releasedAt?: string;
}

export interface ForcedManualBlockResult {
  block: TemporalBlock;
  cancelledReservationsCount: number;
  cancelledReservationIds: string[];
  notifiedHolderIds: string[];
  notificationsEmitted: number;
}

export interface CapacityWindow {
  startAt: string;
  endAt: string;
  remainingCapacity: number;
}

export interface EffectiveAvailability {
  resourceId: string;
  resourceStatus: ResourceStatus;
  capacity: number;
  rangeStart: string;
  rangeEnd: string;
  availableWindows: TimeInterval[];
  availableCapacityWindows?: CapacityWindow[];
}

export interface ReservationLineRequest {
  resourceId: string;
  startAt: string;
  endAt: string;
  requestedUnits?: number;
}

export interface CreateReservationCommand {
  resourceId?: string;
  startAt?: string;
  endAt?: string;
  requestedUnits?: number;
  requestedHolderId?: string;
  lines?: ReservationLineRequest[];
}

export interface ModifyReservationCommand {
  resourceId?: string;
  startAt?: string;
  endAt?: string;
  requestedUnits?: number;
  lines?: ReservationLineRequest[];
}

export interface ReservationLineItem {
  id: string;
  reservationId: string;
  lineNumber: number;
  resourceId: string;
  resourceRootId: string;
  startAt: string;
  endAt: string;
  requestedUnits: number;
  exclusive: boolean;
  status: 'ACTIVE' | 'RELEASED' | 'CANCELLED';
  lineAmountMinor: number;
  currencyCode: string;
}

export interface Reservation {
  id: string;
  requesterId: string;
  holderId: string;
  originScope: OperationalScope;
  status: ReservationStatus;
  pendingReason?: string;
  expiresAt?: string;
  totalAmountMinor: number;
  currencyCode: string;
  paymentStatus: string;
  attendanceStatus: string;
  version: number;
  createdAt: string;
  updatedAt: string;
  lines: ReservationLineItem[];
}

export interface ReservationActorSummary {
  userId: string;
  displayName: string;
  anonymized: boolean;
}

export interface BackOfficeReservation {
  reservation: Reservation;
  requesterSummary: ReservationActorSummary;
  holderSummary: ReservationActorSummary;
}

export interface AgendaSessionItem {
  reservationId: string;
  lineId: string;
  lineNumber: number;
  reservationStatus: ReservationStatus;
  attendanceStatus: string;
  holderId: string;
  requesterId: string;
  startAt: string;
  endAt: string;
  requestedUnits: number;
}

export interface ProfessionalAgenda {
  personResourceId: string;
  resourceCode: string;
  resourceName: string;
  from?: string;
  to?: string;
  items: AgendaSessionItem[];
}

export interface CancelProfessionalSessionCommand {
  resourceId: string;
  sessionStartAt: string;
  sessionEndAt: string;
  reason?: string;
}

export interface ProfessionalSessionCancelResult {
  sessionResourceId: string;
  sessionStartAt: string;
  sessionEndAt: string;
  cancelledReservationsCount: number;
  cancelledReservationIds: string[];
  affectedHolderUserIds: string[];
  notificationsEmitted: number;
}

export interface ReservationHistoryEntry {
  id: string;
  reservationId: string;
  changeType: HistoryChangeType;
  previousStatus?: string;
  newStatus: string;
  actorType: ActorType;
  requesterId?: string;
  holderId?: string;
  operationalScope: OperationalScope;
  snapshotBeforeJson?: string;
  snapshotAfterJson: string;
  correlationId?: string;
  occurredAt: string;
}

export interface AuditActorSummary {
  userId: string;
  displayName: string;
  anonymized: boolean;
}

export interface AuditLogEntry {
  id: string;
  correlationId: string;
  operationCode: string;
  targetEntityType: string;
  targetEntityId?: string;
  actorType: ActorType;
  requesterId?: string;
  requesterSummary?: AuditActorSummary;
  holderId?: string;
  holderSummary?: AuditActorSummary;
  actorRole?: string;
  operationalScope: OperationalScope;
  outcome: AuditOutcome;
  rejectionCategory?: string;
  violatedRuleOrPolicyId?: string;
  detailsJson: string;
  occurredAt: string;
}

export interface ErrorCatalogEntry {
  id: string;
  code: string;
  numericValue: number;
  familyCode: number;
  moduleCode: number;
  httpStatus: number;
  defaultMessage: string;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export type OrganizationStatus = 'PROVISIONING' | 'ACTIVE' | 'SUSPENDED' | 'ARCHIVED';
export type ProvisioningStepCode =
  | 'CREATE_TENANT_DB'
  | 'REGISTER_ORGANIZATION_CATALOG'
  | 'RUN_TENANT_MIGRATIONS'
  | 'CREATE_INITIAL_ADMIN'
  | 'SEED_ORG_SETTINGS'
  | 'FINALIZE_ACTIVE';
export type ProvisioningStepStatus = 'PENDING' | 'COMPLETED' | 'FAILED';

export interface PlatformLoginCommand {
  email: string;
  password: string;
}

export interface PlatformAuthTokenBundle {
  tokenType: string;
  accessToken: string;
  expiresAt: string;
  adminId: string;
  actorType: ActorType;
  actorRole: string;
  operationalScope: OperationalScope;
}

export interface PlatformOrganization {
  id: string;
  slug: string;
  name: string;
  status: OrganizationStatus;
  initialTimeZoneId: string;
  dbHost: string;
  dbPort: number;
  dbName: string;
  currentSchemaVersion: string;
  createdAt: string;
  updatedAt: string;
  archivedAt?: string;
}

export interface ProvisioningStepItem {
  id: string;
  organizationId: string;
  stepOrder: number;
  stepCode: ProvisioningStepCode;
  status: ProvisioningStepStatus;
  attemptCount: number;
  lastErrorDetail?: string;
  startedAt?: string;
  completedAt?: string;
}

export interface PlatformOrganizationDetail {
  organization: PlatformOrganization;
  steps: ProvisioningStepItem[];
}

export interface CreatePlatformOrganizationCommand {
  slug: string;
  name: string;
  initialTimeZoneId: string;
  initialAdminAddress: string;
  initialAdminDisplayName: string;
  initialAdminSecret: string;
}

export interface PlatformAuditEntry {
  id: string;
  correlationId: string;
  platformAdminId: string;
  targetOrganizationId?: string;
  operationCode: string;
  outcome: AuditOutcome;
  rejectionCategory?: string;
  detailsJson: string;
  occurredAt: string;
}

export interface OrganizationSettings {
  singletonKey: boolean;
  organizationId: string;
  timeZoneId: string;
  defaultCurrencyCode: string;
  maxResourceDepth: number;
  seriesMaxHorizonDays: number;
  seriesMaxOccurrences: number;
  waitlistMaxEntries: number;
  waitlistOfferWindowMinutes: number;
  approvalExpirationWindowHours: number;
  attendanceAutoCompleteWindowHours: number;
  allowStandardUserSpaceBooking: boolean;
  updatedAt: string;
}

export interface UpdateOrganizationSettingsCommand {
  timeZoneId: string;
  defaultCurrencyCode: string;
  maxResourceDepth: number;
  seriesMaxHorizonDays: number;
  seriesMaxOccurrences: number;
  waitlistMaxEntries: number;
  waitlistOfferWindowMinutes: number;
  approvalExpirationWindowHours: number;
  attendanceAutoCompleteWindowHours: number;
  allowStandardUserSpaceBooking: boolean;
}
