export class UiValidationException extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'UiValidationException';
  }
}
