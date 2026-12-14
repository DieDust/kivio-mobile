import type { ChatProtocolEvent, ChatSyncResult } from './chatProtocol'
export function validateEvent(input: unknown): input is ChatProtocolEvent
export function validateSync(input: unknown): input is ChatSyncResult
