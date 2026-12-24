export const cadences = ['once', 'daily', 'weekdays'] as const
export const taskKinds = ['reminder', 'agent', 'status'] as const
export type Cadence = (typeof cadences)[number]
export type TaskKind = (typeof taskKinds)[number]
export type PhoneSchedule = {
  id: string
  kind: TaskKind
  repeat: Cadence
  time: string
  nextAt: number
  enabled: boolean
  prompt: string
  model?: string
  profile?: string
  decisionProfile?: string
  lastAt?: number
  result?: string
  metrics?: { id: string; value: string }[]
  sources?: {url:string;label:string}[]
  status?: 'elapsed' | 'ok' | 'review' | 'failed' | 'running' | 'interrupted'
  reason?: string
}
export const two = (n: number) => String(n).padStart(2, '0')
export const wallClock = (date: Date) => two(date.getHours()) + ':' + two(date.getMinutes())
export function clockSetting(hour: string, minute: string) {
  return /^\d{1,2}$/.test(hour) && /^\d{1,2}$/.test(minute) && Number(hour) < 24 && Number(minute) < 60
    ? two(Number(hour)) + ':' + two(Number(minute))
    : undefined
}
// Preview uses local calendar days, including weekends and daylight-saving
// transitions. The authoritative timestamp is always the one returned by the native scheduler.
export function nextOccurrence(time: string, repeat: Cadence, now: number) {
  const [h, m] = time.split(':').map(Number)
  for (let i = 0; i < 8; i++) {
    const day = new Date(now)
    day.setDate(day.getDate() + i)
    day.setHours(h, m, 0, 0)
    if (day.getTime() > now && (repeat !== 'weekdays' || (day.getDay() > 0 && day.getDay() < 6)))
      return day.getTime()
  }
  return undefined
}
export function scheduleRefresh(rows: PhoneSchedule[], now: number) {
  if (rows.some((row) => row.status === 'running')) return 1200
  const first = Math.min(...rows.filter((row) => row.enabled).map((row) => row.nextAt))
  if (!Number.isFinite(first)) return undefined
  if (first <= now) return now - first > 60_000 ? 30_000 : 3500
  return Math.min(first - now + 350, 2147483647)
}
