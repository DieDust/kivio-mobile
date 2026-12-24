// Expo intentionally skips Android view-state restoration. Only carry an opaque
// window identifier across recreation. The PTY handle never enters the Bundle.
module.exports = function androidWindow(src) {
  const activity = 'class MainActivity : ReactActivity() {'
  if (src.includes('putString("kivioWindow", this@MainActivity.kivioWindow)')) return src
  const launch = /(fabricEnabled\s*\))\s*\{\s*\}/
  if (!src.includes(activity) || !src.includes('super.onCreate(null)') || !launch.test(src))
    throw new Error('MainActivity window restoration template changed')
  return src
    .replace(
      activity,
      activity +
        `
  private var kivioWindow = java.util.UUID.randomUUID().toString()

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString("kivio.window", kivioWindow)
  }
`,
    )
    .replace(
      'super.onCreate(null)',
      `kivioWindow = savedInstanceState?.getString("kivio.window") ?: kivioWindow
    super.onCreate(null)`,
    )
    .replace(
      launch,
      `$1 {
            override fun getLaunchOptions(): Bundle = (super.getLaunchOptions() ?: Bundle()).apply {
              putString("kivioWindow", this@MainActivity.kivioWindow)
            }
          }`,
    )
}
