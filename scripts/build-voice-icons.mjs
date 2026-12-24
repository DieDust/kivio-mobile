// Generate the small offline icon set for a cold Android voice session from
// the same Lucide package and icon mapping as the React chat components.
import { readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
const root = new URL('../', import.meta.url)
const library = new URL('node_modules/lucide-react-native/', root)
const output = new URL('modules/kivio-agent/android/src/main/resources/', root)
const read = (url) => readFileSync(fileURLToPath(url), 'utf8').replaceAll('\r', '')
const put = (name, data) => writeFileSync(new URL(name, output), data)
const mapping = read(new URL('src/ui/phoneCards.tsx', root)).split('const icons:')[1].split('\n}')[0]
const icons = Object.fromEntries(
  [...mapping.matchAll(/^  (\w+): (\w+),/gm)].map(([, id, component]) => [id, component]),
)
const ids = {
  ...icons,
  back: 'ArrowLeft',
  next: 'ChevronRight',
  remove: 'X',
  plus: 'Plus',
  check: 'Check',
  star: 'Sparkles',
  save: 'BookmarkPlus',
  table: 'Table2',
  plot: 'ChartNoAxesCombined',
  metric: 'ChartNoAxesColumn',
  reset: 'RotateCcw',
  up: 'ChevronUp',
  down: 'ChevronDown',
  list: 'ListChecks',
  alert: 'CircleExclamationPoint',
  unknown: 'Cpu',
}
const shapes = {}
const parse = createRequire(import.meta.url)('json5').parse
for (const [id, component] of Object.entries(ids)) {
  const name = component.replace(/[A-Z]|\d+/g, (l) => '-' + l.toLowerCase()).slice(1)
  const raw = read(new URL('dist/esm/icons/' + name + '.mjs', library))
  if (!raw.includes('const __iconData = ')) throw new Error(name + ' ' + raw.slice(0, 155))
  const data = parse(raw.split('const __iconData = ')[1].split(';\n')[0])
  shapes[id] = data.node.map(([type, { key, ...args }]) => [type, args])
}
const labels = JSON.parse(read(new URL('phone-tools.json', output)))
const keys = (obj) => Object.keys(obj).sort().join('|')
if (keys(icons) !== keys(labels.tools) || keys(icons) !== keys(labels.en.tools) ||
    keys(labels.states) !== keys(labels.en.states)) throw Error('Missing tool icon or translation')
for (const catalog of [labels, labels.en]) {
  for (const [id, pair] of Object.entries(catalog.tools)) {
    if (pair.length !== 2 || pair.some((text) => !text.trim())) throw Error('Missing label for ' + id)
  }
}
put('phone-icons.json', JSON.stringify(shapes) + '\n')
put('phone-icons-LICENSE.txt', read(new URL('LICENSE', library)).trim() + '\n')
