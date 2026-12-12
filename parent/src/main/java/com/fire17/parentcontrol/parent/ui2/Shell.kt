package com.fire17.parentcontrol.parent.ui2

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.AppLock
import com.fire17.parentcontrol.parent.android.QuickNotifications
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.ui.AddParentScreen
import com.fire17.parentcontrol.parent.ui.AppsScreen
import com.fire17.parentcontrol.parent.ui.AppsTimeScreen
import com.fire17.parentcontrol.parent.ui.ContactsScreen
import com.fire17.parentcontrol.parent.ui.KidOptsScreen
import com.fire17.parentcontrol.parent.ui.LockScreen
import com.fire17.parentcontrol.parent.ui.Message
import com.fire17.parentcontrol.parent.ui.PinScreen
import com.fire17.parentcontrol.parent.ui.Say
import com.fire17.parentcontrol.parent.ui.UnreadableScreen
import com.fire17.parentcontrol.parent.ui.WeeklyScreen
import com.fire17.parentcontrol.parent.android.KidAppShare
import com.fire17.parentcontrol.parent.logic.V2Root
import com.fire17.parentcontrol.parent.logic.V2RootRule
import com.fire17.parentcontrol.parent.ui2.onboarding.FirstRun
import com.fire17.parentcontrol.parent.ui2.onboarding.KidInstallPage
import com.fire17.parentcontrol.parent.ui2.onboarding.ConnectPage
import com.fire17.parentcontrol.parent.ui2.onboarding.firstRunNeeded
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Parent v2, slice 1 (PARENT-V2-DESIGN §9.2): the shell. Three places one tap apart (Home, Rules,
 * Settings), the child chips, and a back stack of pages held with rememberSaveable. No navigation
 * library. ONE BackHandler implements §6 rule 1: back closes the top page (a page reached by a jump goes
 * back to where the jump started, because every page is pushed on the one stack); from the root of Rules
 * or Settings it goes to Home; from Home it leaves the app.
 *
 * The root order is [V2RootRule] (pure, tested): unreadable data (behind the lock), the first run ONLY while no
 * child is connected, the lock screen, the shell. From the first child on, the lock screen comes first on every open.
 */

/** The v2 root, chosen by MainActivity when the app is built with -Pnext. Same parameters as [com.fire17.parentcontrol.parent.ui.ParentUi]. */
@Composable
fun ParentUiV2(
    controller: ParentController,
    lock: AppLock,
    locked: Boolean,
    onUnlocked: () -> Unit,
    onChanged: () -> Unit,
    incomingPairText: String? = null,
    onPairTextTaken: () -> Unit = {},
) {
    val ctx = LocalContext.current
    // The install page's share copy is deleted once per process at start (and whenever that page is left).
    LaunchedEffect(Unit) {
        if (!shareCleaned) { shareCleaned = true; withContext(Dispatchers.IO) { KidAppShare.cleanup(ctx.applicationContext) } }
    }
    ParentThemeV2 {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val unreadable by controller.unreadableAtStart.collectAsState()
            val vault by controller.vault.collectAsState()
            // Re-read when the name or the children change, and when the first run ends (it wrote its file).
            var ended by remember { mutableIntStateOf(0) }
            val due = remember(unreadable, vault.parentName == null, vault.children.isEmpty(), ended) {
                !unreadable && vault.children.isEmpty() && firstRunNeeded(ctx, controller)
            }
            // Once shown, the first run stays until it reports done ("connected" follows the pairing, when a child exists).
            var showing by remember { mutableStateOf(false) }
            // The child just connected by the first run: Home opens on it.
            var firstChild by remember { mutableStateOf<String?>(null) }
            when (V2RootRule.of(unreadable, vault.children.size, due, showing, locked)) {
                V2Root.UNREADABLE -> UnreadableScreen(controller)
                V2Root.LOCK -> LockScreen(lock, onUnlocked)
                V2Root.FIRST_RUN -> {
                    SideEffect { showing = true }
                    FirstRun(controller, lock, incomingPairText, onPairTextTaken) { childId ->
                        // The parent confirmed the app lock in the first run (step 4): Home follows without a second prompt.
                        if (!lock.policy.isLocked) onUnlocked()
                        firstChild = childId
                        showing = false
                        ended++
                    }
                }
                V2Root.SHELL -> ParentShell(controller, lock, onChanged, incomingPairText, onPairTextTaken, initialChild = firstChild)
            }
        }
    }
}

/** Once per process: a rotation recreates the activity while the share sheet may still be reading the copy. */
@Volatile private var shareCleaned = false

// ------------------------------------------------------------------------------------ routes

/** A page on the back stack, as a saveable string "kind|childId". */
internal enum class Kind { CONNECT, INSTALL_UPDATE, APPS_TIME, APPS, WEEKLY, ROUTINE, CONTACTS, CONTACTS_FOR_LIMITED, PIN, ADD_PARENT, KID_OPTS,
    CHILD, REQUESTS, HOME_CHOICE, LOOK, HEALTH, NOTIFICATIONS, SHORTCUTS, WATCH, GENIE }

internal data class Route(val kind: Kind, val id: String = "") {
    fun encode(): String = "${kind.name}|$id"

    companion object {
        fun decode(s: String): Route? {
            val k = Kind.entries.firstOrNull { it.name == s.substringBefore('|') } ?: return null
            return Route(k, s.substringAfter('|', ""))
        }
    }
}

/** Opens a page on top of the current one. */
internal typealias Go = (Route) -> Unit

/**
 * The shell after unlock. [initialTab] / [initialStack] / [initialChild] / [initialDaySheet] / [initialNowSheet] exist for the screenshots only.
 */
@Composable
internal fun ParentShell(
    controller: ParentController,
    lock: AppLock,
    onChanged: () -> Unit,
    incomingPairText: String? = null,
    onPairTextTaken: () -> Unit = {},
    initialTab: String = V2_TABS.first().id,
    initialStack: List<Route> = emptyList(),
    initialChild: String? = null,
    initialDaySheet: String? = null,
    initialNowSheet: String? = null,
) {
    ParentThemeV2 {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Shell(controller, lock, onChanged, incomingPairText, onPairTextTaken, initialTab, initialStack, initialChild, initialDaySheet, initialNowSheet)
        }
    }
}

@Composable
private fun Shell(
    controller: ParentController,
    lock: AppLock,
    onChanged: () -> Unit,
    incomingPairText: String?,
    onPairTextTaken: () -> Unit,
    initialTab: String,
    initialStack: List<Route>,
    initialChild: String?,
    initialDaySheet: String? = null,
    initialNowSheet: String? = null,
) {
    val ctx = LocalContext.current
    val vault by controller.vault.collectAsState()
    // The open tab, by its stable id (a removed or renamed tab falls back to the first).
    var tabId by rememberSaveable { mutableStateOf(initialTab) }
    val homeTab = V2_TABS.first()
    val tab = V2_TABS.firstOrNull { it.id == tabId } ?: homeTab
    // The back stack: one line per page, "kind|id". A String survives rotation and process death as is.
    var stackText by rememberSaveable { mutableStateOf(initialStack.joinToString("\n") { it.encode() }) }
    val stack = stackText.split('\n').mapNotNull { if (it.isEmpty()) null else Route.decode(it) }
    fun setStack(s: List<Route>) { stackText = s.joinToString("\n") { it.encode() } }
    val go: Go = { r -> setStack(stack + r) }
    val pop: () -> Unit = { setStack(stack.dropLast(1)) }
    // The child chosen on the chips: one choice for Home and Rules (§6 rule 2).
    var chosen by rememberSaveable { mutableStateOf(initialChild) }
    val child = vault.children.firstOrNull { it.id == chosen } ?: vault.children.firstOrNull()
    // The last refresh answer per child (memory only, never stored: no "last seen", §6 rule 6).
    val refreshed = remember { mutableStateMapOf<String, NetResult>() }
    var prefill by remember { mutableStateOf<String?>(null) }
    // Band B (§4.8): this phone's per-child guide flags, and Home's actor (the normal-day sheet acts through it, so its
    // result shows under Home's state card exactly like a segment tap). The sheet is open for one child id, or none.
    val guide = rememberGuide()
    val homeActor = rememberActor(lock, onChanged)
    var daySheet by rememberSaveable { mutableStateOf(initialDaySheet) }
    // Slice 3: the open "just for now" sheet, as "KIND|childId" (NowSheet.encode).
    var nowSheet by rememberSaveable { mutableStateOf(initialNowSheet) }

    // §6 "two side effects the builder must carry over": in the old arrangement they hang on Home's rows.
    // Here they run once after unlock (this composable exists only after the lock screen).
    LaunchedEffect(Unit) {
        QuickNotifications.ensureWatching(ctx)
        QuickNotifications.refresh(ctx)
        runCatching { controller.checkRequests() }
    }
    // A scanned pairing link: the pairing page with the text filled in (only after the lock and the name).
    LaunchedEffect(incomingPairText) {
        if (incomingPairText != null) {
            prefill = incomingPairText
            setStack(stack.filterNot { it.kind == Kind.CONNECT } + Route(Kind.CONNECT))
            onPairTextTaken()
        }
    }

    // ONE back handler (§6 rule 1). Pages that open something inside themselves (the routine editor) keep
    // their own, which Compose asks first because it is composed later.
    BackHandler(enabled = stack.isNotEmpty() || tab != homeTab) {
        if (stack.isNotEmpty()) pop() else tabId = homeTab.id
    }

    val top = stack.lastOrNull()
    if (top != null) {
        PageFor(controller, lock, onChanged, top, prefill, pop, go, guide,
            onGuideShown = { id -> chosen = id; setStack(emptyList()); tabId = homeTab.id },
            onPaired = { id -> prefill = null; chosen = id; setStack(emptyList()); tabId = homeTab.id },
            onPairBack = { prefill = null; pop() },
            onPrefillTaken = { prefill = null })
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab.root) {
                    TabRoot.HOME -> HomeTab(controller, lock, onChanged, child, refreshed, onSelect = { chosen = it }, go = go,
                        actor = homeActor, guide = guide, onDaySheet = { daySheet = it }, onNowSheet = { nowSheet = it.encode() })
                    TabRoot.RULES -> RulesTab(controller, lock, onChanged, child, onSelect = { chosen = it }, go = go)
                    TabRoot.SETTINGS -> SettingsTab(controller, go = go)
                }
            }
            PTabBar(V2_TABS, tab.id, mapOf(homeTab.id to homeDot(controller, vault)), onTab = { tabId = it.id })
        }
        // A-guide-day: over the whole shell (scrim over the tab bar too), only while Home is the open tab.
        DaySheet(controller, daySheet?.takeIf { tab == homeTab }?.let { vault.child(it) }, guide, homeActor, go, onClose = { daySheet = null })
        val ns = NowSheet.decode(nowSheet)?.takeIf { tab == homeTab }
        NowSheetHost(controller, ns, ns?.let { vault.child(it.childId) }, homeActor.busy,
            run = { c -> guidedRun(homeActor, guide, c.id) }, onClose = { nowSheet = null })
    }
}

/** A tab's root page: the status-bar inset on top (the tab bar takes the bottom), the gutter, one rhythm. */
@Composable
internal fun TabPage(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

/** The dot on the Home tab: a problem (any child's notice, or saving failed) before a waiting request. */
@Composable
private fun homeDot(controller: ParentController, vault: com.fire17.parentcontrol.parent.logic.Vault): HomeDot {
    val inbox by controller.inbox.all.collectAsState()
    val storage by controller.storageProblem.collectAsState()
    return when {
        storage || vault.children.any { it.notice != null || it.v2.notice != null } -> HomeDot.PROBLEM
        vault.children.any { inbox[it.id].orEmpty().isNotEmpty() && controller.inbox.of(it.id).isNotEmpty() } -> HomeDot.REQUEST
        else -> HomeDot.NONE
    }
}

/** Every page the shell can push. The existing screens are used whole; their "back" pops the stack. */
@Composable
private fun PageFor(
    controller: ParentController,
    lock: AppLock,
    onChanged: () -> Unit,
    r: Route,
    prefill: String?,
    pop: () -> Unit,
    go: Go,
    guide: GuideUi,
    onGuideShown: (String) -> Unit,
    onPaired: (String) -> Unit,
    onPairBack: () -> Unit,
    onPrefillTaken: () -> Unit,
) {
    val id = r.id
    when (r.kind) {
        Kind.CONNECT -> ConnectPage(controller, prefill, onPrefillTaken = onPrefillTaken, onBack = onPairBack, onPaired = onPaired)
        Kind.INSTALL_UPDATE -> KidInstallPage(forUpdate = true, onBack = pop, onInstalled = pop)
        Kind.APPS_TIME -> AppsTimeScreen(controller, lock, id, onBack = pop, onChanged = onChanged)
        Kind.APPS -> AppsScreen(controller, lock, id, onBack = pop, onChanged = onChanged)
        Kind.WEEKLY -> WeeklyScreen(controller, lock, id, onBack = pop, onChanged = onChanged)
        // A routine row or "add a routine" on the Rules root (§5.2 R7, R8): the existing weekly screen, opened on its
        // existing editor for that routine (id "childId/routineId", or WEEKLY_NEW). Its OK and its one Save are unchanged.
        Kind.ROUTINE -> com.fire17.parentcontrol.parent.logic.RoutineRef.decode(id).let { ref ->
            if (ref == null) androidx.compose.runtime.LaunchedEffect(id) { pop() }
            else WeeklyScreen(controller, lock, ref.first, onBack = pop, onChanged = onChanged, initialOpen = ref.second)
        }
        Kind.CONTACTS -> ContactsScreen(controller, lock, id, onBack = pop, onChanged = onChanged, numbersOnly = true)
        // "Limited" needs a parent's number first (§5.1): one line on top of the existing numbers page. The top inset is
        // applied (and consumed) here, so the page below does not pad for the status bar a second time.
        Kind.CONTACTS_FOR_LIMITED -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
            Message(stringResource(R.string.v2_limited_needs_number), Say.NOTE, Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp))
            Box(Modifier.weight(1f)) { ContactsScreen(controller, lock, id, onBack = pop, onChanged = onChanged) }
        }
        // G7 of band B: a code saved from this phone (`setPin` answered OK) ticks the step, wherever the page was opened.
        Kind.PIN -> PinScreen(controller, lock, id, onBack = pop, onSaved = { guide.pin(id) })
        Kind.ADD_PARENT -> AddParentScreen(controller, lock, id, onBack = pop)
        Kind.KID_OPTS -> KidOptsScreen(controller, lock, id, onBack = pop, onChanged = onChanged)
        Kind.CHILD -> ChildSettingsPage(controller, lock, id, onChanged, pop, go, guide, onGuideShown = { onGuideShown(id) })
        Kind.REQUESTS -> RequestsPage(controller, lock, id, onChanged, pop)
        Kind.HOME_CHOICE -> HomeChoicePage(controller, lock, id, onChanged, pop)
        Kind.LOOK -> LookPage(controller, lock, id, onChanged, pop)
        Kind.HEALTH -> HealthPage(controller, id, pop)
        Kind.NOTIFICATIONS -> NotificationsPage(controller, pop)
        Kind.SHORTCUTS -> ShortcutsPage(pop)
        Kind.WATCH -> WatchPage(controller, lock, pop)
        Kind.GENIE -> com.fire17.parentcontrol.parent.genie.GeniePage(lock, pop)
    }
}
