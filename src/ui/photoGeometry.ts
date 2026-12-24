export type Point = { x: number; y: number }
export type PhotoSize = { width: number; height: number }
export type PhotoPose = Point & { scale: number }
export const resting: PhotoPose = { x: 0, y: 0, scale: 1 }
const clamp = (value: number, bound: number) => (bound > 0 ? Math.max(-bound, Math.min(bound, value)) : 0)
export function fitPhoto(room: PhotoSize, ratio: number): PhotoSize {
  const width = Math.max(1, room.width)
  const height = Math.max(1, room.height)
  if (!Number.isFinite(ratio) || ratio <= 0) return { width, height }
  return width / height > ratio ? { width: height * ratio, height } : { width, height: width / ratio }
}
export function cropPhoto(room: PhotoSize, photo: PhotoSize, pose: PhotoPose): PhotoPose {
  const scale = Math.min(5, Math.max(1, pose.scale))
  const bound = (edge: number, viewport: number) => Math.max(0, (scale * edge - viewport) / 2)
  return {
    scale,
    x: clamp(pose.x, bound(photo.width, room.width)),
    y: clamp(pose.y, bound(photo.height, room.height)),
  }
}
// Both points are relative to centre. The same pixel under the starting
// centroid stays under the new one, until the image reaches an edge.
export function zoomPhoto(
  room: PhotoSize,
  photo: PhotoSize,
  pose: PhotoPose,
  scale: number,
  from: Point,
  to = from,
) {
  const next = Math.min(5, Math.max(1, scale))
  const factor = next / pose.scale
  return cropPhoto(room, photo, {
    scale: next,
    x: to.x - (from.x - pose.x) * factor,
    y: to.y - (from.y - pose.y) * factor,
  })
}
export function doubleTapPhoto(room: PhotoSize, photo: PhotoSize, pose: PhotoPose, point: Point) {
  if (pose.scale > 1.02) return resting
  const fill = Math.max(room.width / photo.width, room.height / photo.height)
  return zoomPhoto(room, photo, pose, Math.max(2.25, Math.min(3.5, fill)), point, { x: 0, y: 0 })
}
