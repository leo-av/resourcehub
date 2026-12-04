export interface BookingDraftLine {
  resourceId: string;
  startAt: string;
  endAt: string;
  requestedUnits: number;
  maxSelectableUnits?: number;
}
