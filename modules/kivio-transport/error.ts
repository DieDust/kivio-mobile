export class TransportError extends Error {
  constructor(public readonly code: string, public readonly status = 0) {
    super(code)
    this.name = 'TransportError'
  }
}
