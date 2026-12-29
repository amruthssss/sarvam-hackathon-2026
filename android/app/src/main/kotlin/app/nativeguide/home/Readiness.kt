package app.nativeguide.home

/** What `GET /healthz` reported, or why it was not asked. */
enum class ServerStatus { NOT_SET, CHECKING, LIVE, DEMO, UNREACHABLE }

enum class ReadinessKind { GUIDE_SERVICE, MICROPHONE, SERVER }

/**
 * One line of the home screen's readiness card. [actionLabel] is the button shown for a row that is not
 * ready, or null when there is nothing for the user to do. Every action only opens a system screen, the
 * permission prompt or the demo setup; the app never turns anything on by itself. [waiting] shows a
 * spinner: a row not ready with nothing to do is still being checked, unless it says otherwise.
 */
data class ReadinessRow(
    val kind: ReadinessKind,
    val ready: Boolean,
    val status: String,
    val actionLabel: String?,
    val waiting: Boolean = !ready && actionLabel == null,
)

private const val TURN_ON = "Turn on"

/** [devSettings] (T2): only a dev-settings build can set a server up, in Demo setup. */
fun readinessRows(
    serviceOn: Boolean,
    micAllowed: Boolean,
    server: ServerStatus,
    devSettings: Boolean,
): List<ReadinessRow> = listOf(
    if (serviceOn) {
        ReadinessRow(ReadinessKind.GUIDE_SERVICE, ready = true, status = "On", actionLabel = null)
    } else {
        ReadinessRow(ReadinessKind.GUIDE_SERVICE, ready = false, status = "Off", actionLabel = TURN_ON)
    },
    if (micAllowed) {
        ReadinessRow(ReadinessKind.MICROPHONE, ready = true, status = "Allowed", actionLabel = null)
    } else {
        ReadinessRow(ReadinessKind.MICROPHONE, ready = false, status = "Not allowed", actionLabel = TURN_ON)
    },
    serverRow(server, devSettings),
)

private fun serverRow(server: ServerStatus, devSettings: Boolean): ReadinessRow = when (server) {
    ServerStatus.LIVE -> ReadinessRow(ReadinessKind.SERVER, ready = true, status = "Live", actionLabel = null)
    ServerStatus.DEMO -> ReadinessRow(ReadinessKind.SERVER, ready = true, status = "Demo mode", actionLabel = null)
    ServerStatus.UNREACHABLE ->
        ReadinessRow(ReadinessKind.SERVER, ready = false, status = "Can't reach", actionLabel = "Retry")
    ServerStatus.NOT_SET ->
        if (devSettings) {
            ReadinessRow(ReadinessKind.SERVER, ready = false, status = "Not set up", actionLabel = "Set up")
        } else {
            // The person's build has nothing to set up: the server comes with the app.
            ReadinessRow(ReadinessKind.SERVER, ready = false, status = NO_SERVER_YET, actionLabel = null, waiting = false)
        }
    ServerStatus.CHECKING ->
        ReadinessRow(ReadinessKind.SERVER, ready = false, status = "Checking\u2026", actionLabel = null)
}

/**
 * Whether `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` lists this service. The setting is a colon
 * list of flattened component names, `pkg/full.Class` or the short `pkg/.Class`, which (as in
 * `ComponentName.unflattenFromString`) means the class name is the package followed by `.Class`.
 */
fun isServiceEnabled(enabledServices: String?, packageName: String, className: String): Boolean {
    if (enabledServices.isNullOrEmpty()) return false
    return enabledServices.split(':').any { entry ->
        val slash = entry.indexOf('/')
        if (slash <= 0) return@any false
        val entryPackage = entry.substring(0, slash).trim()
        val rawClass = entry.substring(slash + 1).trim()
        val entryClass = if (rawClass.startsWith('.')) entryPackage + rawClass else rawClass
        entryPackage.equals(packageName, ignoreCase = true) && entryClass.equals(className, ignoreCase = true)
    }
}
