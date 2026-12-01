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
}

export interface PatchResourceStatusCommand {
  status: ResourceStatus;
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

export interface EffectiveAvailability {
  resourceId: string;
  resourceStatus: ResourceStatus;
  capacity: number;
  rangeStart: string;
  rangeEnd: string;
  availableWindows: TimeInterval[];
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
