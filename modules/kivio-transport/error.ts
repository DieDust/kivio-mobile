export class TransportError extends Error {
  constructor(
    public readonly code: string,
    public readonly status = 0,
    public readonly retryAfter?: number,
  ) {
    super(code)
    this.name = 'TransportError'
  }
}
