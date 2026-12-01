export class ClockBusiness {
  private readonly nowProvider: () => Date;

  constructor(nowProvider: () => Date = () => new Date()) {
    this.nowProvider = nowProvider;
  }

  now(): Date {
    return this.nowProvider();
  }

  nowIso(): string {
    return this.nowProvider().toISOString();
  }
}
