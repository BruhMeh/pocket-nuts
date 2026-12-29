package com.brumeh.pocketnuts

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import android.content.Context
import android.os.Bundle
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalFocusManager
import com.brumeh.pocketnuts.ui.HintBar
import com.brumeh.pocketnuts.ui.WarnLine
import com.brumeh.pocketnuts.ui.openConfirms
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.Alignment
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import android.view.ViewGroup
import android.view.ViewTreeObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import com.brumeh.pocketnuts.ui.focusRing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.debloat.DebloatScreen
import com.brumeh.pocketnuts.battery.BatteryScreen
import com.brumeh.pocketnuts.optimize.FixesScreen
import com.brumeh.pocketnuts.optimize.OptimizeScreen
import com.brumeh.pocketnuts.tdp.PerformanceScreen
import androidx.compose.runtime.CompositionLocalProvider
import com.brumeh.pocketnuts.ui.HomeScreen
import com.brumeh.pocketnuts.ui.movesOrClicks
import com.brumeh.pocketnuts.ui.tooSoon
import com.brumeh.pocketnuts.ui.UnseenPress
import com.brumeh.pocketnuts.ui.heldWhilePlacing
import com.brumeh.pocketnuts.ui.FocusPlaced
import com.brumeh.pocketnuts.ui.placeFocus
import com.brumeh.pocketnuts.ui.RingHold
import com.brumeh.pocketnuts.ui.LocalPageLoading
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import com.brumeh.pocketnuts.ui.LocalPageControls
import com.brumeh.pocketnuts.ui.PressTracker
import com.brumeh.pocketnuts.ui.PageControls
import com.brumeh.pocketnuts.ui.Arrival
import com.brumeh.pocketnuts.ui.holdsFocus
import com.brumeh.pocketnuts.ui.LocalPageStart
import com.brumeh.pocketnuts.ui.LocalRailShown
import com.brumeh.pocketnuts.ui.HomeState
import com.brumeh.pocketnuts.ui.HomeViewModel
import com.brumeh.pocketnuts.ui.OnboardingScreen
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme

enum class Screen { HOME, DEBLOAT, OPTIMIZE, PERFORMANCE, BATTERY, DEVICE, SETUP }

class MainActivity : ComponentActivity() {
    /** Moves to the previous (-1) or next (1) open section; set while the sections are shown. */
    private var sectionStep: ((Int) -> Unit)? = null

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("ui", Context.MODE_PRIVATE)
        setContent {
            PocketNutsTheme {
                val home: HomeViewModel = viewModel()
                val hs by home.state.collectAsStateWithLifecycle()
                var screen by rememberSaveable {
                    mutableStateOf(if (prefs.getBoolean(KEY_ONBOARDED, false)) Screen.HOME else Screen.SETUP)
                }
                // Opened again from the home screen: straight to the access step.
                var setupAtAccess by rememberSaveable { mutableStateOf(false) }
                // The section a Home control opened: B back to Home starts on that control. L1/R1 and the rail forget it.
                var openedFrom by rememberSaveable { mutableStateOf<Screen?>(null) }
                LaunchedEffect(Unit) { if (!hs.backends.checked) home.refresh() }
                val toHome = { screen = Screen.HOME }
                // The first-run setup has no way back; its Access step opened again from Home goes back there.
                BackHandler(enabled = screen != Screen.HOME && (screen != Screen.SETUP || setupAtAccess)) { toHome() }

                val content: @Composable () -> Unit = {
                    when (screen) {
                        Screen.SETUP -> OnboardingScreen(
                            vm = home,
                            startAtAccess = setupAtAccess,
                            onFinish = { target ->
                                prefs.edit { putBoolean(KEY_ONBOARDED, true) }
                                screen = target
                            },
                        )
                        Screen.HOME -> HomeScreen(
                            onOpen = { target ->
                                setupAtAccess = target == Screen.SETUP
                                openedFrom = target
                                screen = target
                            },
                            back = openedFrom,
                            vm = home,
                        )
                        Screen.DEBLOAT -> DebloatScreen(onBack = toHome)
                        Screen.OPTIMIZE -> OptimizeScreen(onBack = toHome)
                        Screen.BATTERY -> BatteryScreen(onBack = toHome)
                        Screen.DEVICE -> FixesScreen(onBack = toHome)
                        Screen.PERFORMANCE -> PerformanceScreen(onBack = toHome)
                    }
                }
                // L1/R1 walk the open sections, as in the sibling apps; not during setup.
                DisposableEffect(Unit) {
                    sectionStep = { step ->
                        val open = SECTIONS.map { it.first }.filter { hs.canOpen(it) }
                        val i = open.indexOf(screen)
                        if (i >= 0) {
                            openedFrom = null
                            screen = open[(i + step).mod(open.size)]
                        }
                    }
                    onDispose { sectionStep = null }
                }
                // Most of these handhelds are held sideways: there the sections stay one press away.
                val cfg = LocalConfiguration.current
                // Semantics only (invisible): exposes Modifier.testTag as a resource-id for uiautomator.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    if (screen != Screen.SETUP && cfg.screenWidthDp > cfg.screenHeightDp) {
                        var railOpen by remember { mutableStateOf(false) }
                        // The rail only takes focus from a D-pad Left, so the first focus has to be
                        // sent to the page: at start, after each section change, and on the first
                        // D-pad press (the app opens in touch mode, where a focus request is dropped).
                        val page = remember { FocusRequester() }
                        val railItems = remember { SECTIONS.associate { it.first to FocusRequester() } }
                        // Set while the page sends focus into the rail on purpose (see leftGoesToRail).
                        val railAsked = remember { booleanArrayOf(false) }
                        val focusManager = LocalFocusManager.current
                        val scope = rememberCoroutineScope()
                        // The focused control in the page, from its own focus events (null outside the page).
                        val focusedInPage = remember { arrayOfNulls<LayoutCoordinates>(1) }
                        val pageCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                        val pageStart = remember { mutableStateOf<FocusRequester?>(null) }
                        val controls = remember { PageControls() }
                        // Set by a touch; the next leaving of touch mode is the first key after it.
                        val touched = remember { booleanArrayOf(false) }
                        val bar = with(LocalDensity.current) { TOP_BAR.toPx() }
                        // Focus is still where it was placed: no key pressed since. Only then may a start the page
                        // names later (with its data) move it; a reload that names it again must not move a user's focus.
                        val placed = remember { booleanArrayOf(false) }
                        val pageHasFocus = remember { booleanArrayOf(false) }
                        // How many placings run (a section's and a start named later may overlap).
                        val placing = remember { intArrayOf(0) }
                        val loading = remember { mutableStateOf(false) }
                        val shownPage = { pageCoords[0]?.takeIf { it.isAttached }?.boundsInWindow() }
                        // The page's start; with none named yet (still loading), a control of the page's content on screen,
                        // never the top bar's buttons, which were the only ones there and took the ring meanwhile.
                        // A rail pick that found nothing to focus lets the rail go: until the page's start is placed, focus
                        // coming from outside the page is refused (the view handed it to the first control, the top bar's
                        // Refresh). Only focus this activity asks for ([ourFocus]) goes in meanwhile.
                        val railGap = remember { booleanArrayOf(false) }
                        // Leaving touch mode the view enters Compose from a direction (a control higher up took focus and
                        // its scroll into view, started late, moved the page off the start): refused until our placing ran.
                        val leavingTouch = remember { booleanArrayOf(false) }
                        val ours = remember { booleanArrayOf(false) }
                        fun <T> ourFocus(ask: () -> T): T {
                            ours[0] = true
                            try { return ask() } finally { ours[0] = false }
                        }
                        val focusPage = {
                            val start = pageStart.value
                            ourFocus { if (start != null) controls.focusStart(start) else shownPage()?.let { controls.focusOnScreen(it, bar) } ?: false }
                        }
                        // Focus that no control of the page holds (its control went, a list opened in its place) or that only
                        // Compose put on the top bar: a start named now may take it even after a key.
                        val focusLost = { !pageHasFocus[0] || shownPage()?.let { controls.barFocused(it, bar) } == true }
                        // A start whose control is not composed yet (Home's tiles while the device is read, slow after an
                        // update) takes no focus, silently: tried again until it does, while no key moved focus; then the page.
                        val view = LocalView.current
                        // Never in touch mode (a page opened by a tap): clickables refuse focus there and a text field in use
                        // would lose it, and a soft keyboard sends no key that would stop this; the first key after the touch
                        // places focus instead (the listener below). It waits rather than stops: the app starts in touch mode.
                        suspend fun placeStart(ready: () -> Boolean) {
                            placing[0]++
                            if (BuildConfig.DEBUG) android.util.Log.d("NutsKeys", "placing ${placing[0]} begins at=${android.os.SystemClock.uptimeMillis()}")
                            try {
                                delay(120)
                                if (!ready()) return
                                Arrival.start()
                                repeat(START_TRIES) {
                                    if ((!placed[0] && !focusLost()) || railOpen) return
                                    // A start that already has focus is not placed again: the guard counts from when it took it.
                                    val had = pageStart.value?.holdsFocus() == true
                                    if (!view.isInTouchMode && focusPage()) { if (!had) FocusPlaced.now(); return }
                                    // Loaded with no start and nothing of its content to focus (Battery without a charge limit,
                                    // Debloat without access): nothing is placed, the top bar gets no ring; the first key moves.
                                    if (!loading.value && pageStart.value == null) return
                                    delay(100)
                                }
                                // A start named that never took focus; not while the page still loads (it places its start then).
                                if (!view.isInTouchMode && !loading.value) {
                                    ourFocus { page.placeFocus() }
                                }
                            } finally { placing[0]-- }
                        }
                        // While the page's start is on its way (loading, or named and not composed yet), no D-pad or center
                        // key reaches any control, whichever one Compose focused meanwhile: a center down pressed the hero's
                        // button and stayed drawn pressed once the start took focus (S2 Pro). Kept until the start is placed,
                        // 5 s at most. A loaded page that names no start answers a move at once; a click waits for the placing
                        // to end (heldWhilePlacing), so a double A never reaches a control placed by nobody yet.
                        DisposableEffect(Unit) {
                            holdDpad = { code ->
                                val busy = placing[0] > 0 && !railOpen
                                heldWhilePlacing(code, busy, railOpen, loading.value, pageStart.value != null, busy && pageStart.value?.holdsFocus() == true)
                            }
                            railHasFocus = { railOpen }
                            RingHold.page = page
                            RingHold.keys = { !view.isInTouchMode }
                            RingHold.scope = scope
                            RingHold.onScreen = { shownPage()?.let { shown -> ourFocus { controls.focusOnScreen(shown, bar, pageStart.value) } } }
                            onDispose {
                                holdDpad = { false }; railHasFocus = { false }
                                RingHold.page = null; RingHold.on = false; RingHold.scope = null; RingHold.onScreen = {}
                            }
                        }
                        LaunchedEffect(screen) {
                            if (!railOpen) placeStart { placed[0] = true; true }
                        }
                        LaunchedEffect(pageStart.value) {
                            if (pageStart.value != null && (placed[0] || focusLost()) && !railOpen) placeStart { placed[0] || focusLost() }
                        }
                        DisposableEffect(view) {
                            val listener = ViewTreeObserver.OnTouchModeChangeListener { touch ->
                                if (touch) { touched[0] = true; controls.noteTouch() }
                                val afterTouch = !touch && touched[0]
                                if (!touch) touched[0] = false
                                // The first key after a touch only shows the focus: on the page's start if it is whole on
                                // screen, else on a control that is; with none, the page goes back to its start. Posted:
                                // until Compose has seen the mode change, its clickables refuse focus.
                                // Runs before the view itself leaves touch mode, so the flag is up when it hands focus in.
                                if (!touch && !railOpen) leavingTouch[0] = true
                                if (afterTouch && !railOpen) {
                                    view.post {
                                        try {
                                            val shown = pageCoords[0]?.takeIf { it.isAttached }?.boundsInWindow()
                                            if (railOpen || (shown != null && ourFocus { controls.focusOnScreen(shown, bar, pageStart.value) })) placed[0] = false
                                            else { focusPage(); placed[0] = true }
                                        } finally { leavingTouch[0] = false }
                                    }
                                    return@OnTouchModeChangeListener
                                }
                                // Compose's own first focus may have taken the top bar already: the page's start wins.
                                // Again a frame later: on Android 12 the first request can come before the window has focus.
                                if (!touch && !railOpen) {
                                    focusPage()
                                    placed[0] = true
                                    // Only while no key moved it on since (one may have left touch mode). Leaving it at start
                                    // (requestFocusFromTouch) also enters the view from a direction, which moved focus off the start.
                                    view.post { try { if (placed[0] || !pageHasFocus[0]) focusPage() } finally { leavingTouch[0] = false } }
                                }
                            }
                            val windowFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                                if (focused && !view.isInTouchMode && !railOpen && !pageHasFocus[0]) view.post {
                                    if (BuildConfig.DEBUG) android.util.Log.d("NutsKeys", "window focus back with none in the page: start placed")
                                    focusPage()
                                }
                            }
                            view.viewTreeObserver.addOnTouchModeChangeListener(listener)
                            view.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
                            onDispose {
                                view.viewTreeObserver.removeOnTouchModeChangeListener(listener)
                                view.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus)
                            }
                        }
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            Row(Modifier.fillMaxSize()) {
                                Spacer(Modifier.width(RAIL_WIDTH))
                                Column(Modifier.weight(1f)) {
                                    Box(
                                        Modifier.weight(1f).focusRequester(page).onFocusChanged { pageHasFocus[0] = it.hasFocus; if (!it.isFocused) RingHold.on = false }
                                            .onGloballyPositioned { pageCoords[0] = it }
                                            // Only a key that moves focus or clicks takes it from where it was placed: a held A, a
                                            // trigger or a stick click must not end the placing (A's fallback then pressed a control).
                                            .onPreviewKeyEvent {
                                                if (movesOrClicks(it.nativeKeyEvent.keyCode)) { placed[0] = false; Arrival.end() }
                                                if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown) controls.noteLeft()
                                                false
                                            }
                                            .onFocusedBoundsChanged { focusedInPage[0] = it }
                                            // Only when no control used the key (a text field's cursor, a slider).
                                            .onKeyEvent { e ->
                                                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                                // Right stays on the row: with nothing there it does nothing (Compose jumped to a far
                                                // control, the top bar's Refresh or the Clock control switch).
                                                if (e.key == Key.DirectionRight) {
                                                    val at = focusedInPage[0]?.takeIf { it.isAttached }?.boundsInWindow() ?: return@onKeyEvent false
                                                    controls.focusRightOnRow(at)
                                                    return@onKeyEvent true
                                                }
                                                if (e.key != Key.DirectionLeft) return@onKeyEvent false
                                                val from = focusedInPage[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: return@onKeyEvent false
                                                focusManager.moveFocus(FocusDirection.Left)
                                                // Compose weighs distance and can pick a control far off: see leftGoesToRail.
                                                val to = focusedInPage[0]?.takeIf { it.isAttached }?.boundsInRoot()
                                                val shown = pageCoords[0]?.takeIf { it.isAttached }?.boundsInRoot()
                                                if (to != null && shown != null && leftGoesToRail(from, to, shown)) {
                                                    railAsked[0] = true
                                                    runCatching { railItems.getValue(screen).requestFocus() }
                                                    railAsked[0] = false
                                                }
                                                true
                                            }
                                            // A group, which takes focus itself only while it holds the ring ([RingHold]).
                                            .focusProperties {
                                                canFocus = RingHold.on
                                                enter = { dir ->
                                                    when {
                                                        (railGap[0] || leavingTouch[0]) && !ours[0] -> FocusRequester.Cancel
                                                        // Right from the side menu: back to the control the ring left from, else the
                                                        // page's start (Compose's own search took the nearest control, or the start).
                                                        dir == FocusDirection.Right -> controls.leftFrom()
                                                            ?: pageStart.value?.takeIf { controls.startShown(it) } ?: FocusRequester.Default
                                                        else -> FocusRequester.Default
                                                    }
                                                }
                                            }
                                            .focusTarget(),
                                    ) { CompositionLocalProvider(LocalPageStart provides pageStart, LocalRailShown provides true, LocalPageControls provides controls, LocalPageLoading provides loading, content = content) }
                                    HintBar(stringResource(hintBar(openConfirms.intValue > 0, screen, setupAtAccess, hs.opensAnother(screen))))
                                }
                            }
                            // The open rail draws over the page, which never reflows; the scrim says so.
                            if (railOpen) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
                            SideRail(
                                screen,
                                hs,
                                expanded = railOpen,
                                onSelect = { openedFrom = null; screen = it },
                                page = page,
                                requesters = railItems,
                                asked = { railAsked[0] },
                                enterPage = {
                                    if (focusPage()) FocusPlaced.now() else {
                                        // Not while the start is still to come: the top bar's Refresh is all there is then.
                                        if (!loading.value && pageStart.value == null) ourFocus { page.placeFocus() }
                                        // Nothing in the page takes focus yet (a section still loading): the rail would keep it
                                        // and stay open, and no start is placed while it is open. It lets go, no control takes
                                        // the ring meanwhile (railGap), and the start follows.
                                        if (!page.holdsFocus()) {
                                            railGap[0] = true
                                            focusManager.clearFocus()
                                            scope.launch {
                                                try { placeStart { placed[0] = true; true } } finally { railGap[0] = false }
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.zIndex(1f).onFocusChanged { railOpen = it.hasFocus },
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            Box(Modifier.weight(1f)) { content() }
                            HintBar(stringResource(hintBar(openConfirms.intValue > 0, screen, setupAtAccess, hs.opensAnother(screen))))
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Android can refuse the start in Application.onCreate, when the process comes up before its window is on top.
        val app = application as PocketNutsApp
        if (app.tdp.settings.value.serviceNeeded) runCatching { com.brumeh.pocketnuts.tdp.TdpService.start(this) }
    }

    private val presses = PressTracker()

    /** True while a page's start is still on its way (set by the page): keys that move or click are kept from every control. */
    private var holdDpad: (Int) -> Boolean = { false }

    /** Whether the side rail has focus, for the debug key log only. */
    private var railHasFocus: () -> Boolean = { false }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Debug builds log every key and what happened to it (tag NutsKeys), to see what reaches the window on a device.
        if (!BuildConfig.DEBUG) return route(event).first
        val touch = window.decorView.isInTouchMode
        val hold = holdDpad(event.keyCode)
        val rail = railHasFocus()
        val sincePlaced = FocusPlaced.at?.let { "${event.downTime - it}ms" } ?: "none"
        val (handled, why) = route(event)
        android.util.Log.d(
            "NutsKeys",
            "${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} rep=${event.repeatCount} " +
                "src=0x${Integer.toHexString(event.source)} flags=0x${Integer.toHexString(event.flags)} dev=${event.deviceId} " +
                "touch=$touch hold=$hold rail=$rail sincePlaced=$sincePlaced -> $why handled=$handled",
        )
        return handled
    }

    /** What the window does with a key: whether it is handled, and why (for the debug log). */
    private fun route(event: KeyEvent): Pair<Boolean, String> {
        if (presses.swallow(event.keyCode, event.action, event.repeatCount)) return true to "unseen-press"
        // A held press is dead to its end: its up (A's DPAD_CENTER fallback) would click whatever got focus meanwhile.
        // Every key that moves or clicks, also A before its fallback, and also the repeats of a press begun before
        // the placing: once held, a press is dead to its end, so even held past the 5 s nothing is pressed.
        if (holdDpad(event.keyCode)) { presses.forget(event.keyCode); return true to "held-placing" }
        if (tooSoon(event.keyCode, event.downTime, FocusPlaced.at)) { presses.forget(event.keyCode); return true to "too-soon" }
        // A on a control scrolled out of its pane brings it back and presses nothing; its up (and A's DPAD_CENTER fallback)
        // go with it. Not the first key after a touch, which only shows the focus.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !window.decorView.isInTouchMode && UnseenPress.taken(event.keyCode)) {
            presses.forget(event.keyCode)
            return true to "out-of-view"
        }
        // Start has no action here. Unhandled, Android sends its key map's fallback, DPAD_CENTER, which clicked
        // the focused control; consumed (down and up), after a touch it only shows the focus, like the D-pad.
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && window.decorView.isInTouchMode) {
                findViewById<ViewGroup>(android.R.id.content).getChildAt(0)?.requestFocusFromTouch()
            }
            return true to "start"
        }
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> -1
            KeyEvent.KEYCODE_BUTTON_R1 -> 1
            else -> return super.dispatchKeyEvent(event) to "page"
        }
        val walk = sectionStep ?: return super.dispatchKeyEvent(event) to "page"
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) walk(step)
        return true to "section"
    }

    // Immersive, like the games around it: the 480 dp height is the scarce side on these screens,
    // and the status bar would flash each time focus moves between a game and this app.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        // The first focus waits for the window to leave touch mode, where nothing takes focus. The MICRO 2
        // stays in touch mode whatever its D-pad does, so Welcome and every page opened with nothing
        // focused: leave it once at start, as the quick panel does; a later tap goes back to touch as usual.
        if (hasFocus && !leftTouchAtStart) {
            leftTouchAtStart = true
            if (window.decorView.isInTouchMode) findViewById<ViewGroup>(android.R.id.content).getChildAt(0)?.requestFocusFromTouch()
        }
    }

    private var leftTouchAtStart = false

    companion object {
        private const val KEY_ONBOARDED = "onboarded"
    }
}

private val RAIL_WIDTH = 64.dp

/** How many times (100 ms apart) a page's first focus is tried while its start control is not there yet. */
private const val START_TRIES = 50

/**
 * The hint bar's text: Back in the setup only when its Access step was opened from Home ([setupFromHome]), L1/R1 only
 * while there is another section to go to ([sections]).
 */
internal fun hintBar(confirm: Boolean, screen: Screen, setupFromHome: Boolean, sections: Boolean = true): Int = when {
    confirm -> R.string.hint_bar_confirm
    screen == Screen.SETUP -> if (setupFromHome) R.string.hint_bar_setup_back else R.string.hint_bar_setup
    !sections -> R.string.hint_bar_setup_back
    else -> R.string.hint_bar
}

/** Material's small top app bar: its buttons are not where focus goes after a touch. */
private val TOP_BAR = 64.dp

/** Sections without the access they need are dimmed in the rail and skipped by L1/R1. */
private fun HomeState.canOpen(s: Screen) = when (s) {
    Screen.DEBLOAT -> canDebloat
    Screen.OPTIMIZE -> canOptimize
    Screen.PERFORMANCE -> canPerformance
    Screen.BATTERY -> canBattery
    Screen.DEVICE -> canDevice
    else -> true
}

/** Whether L1/R1 lead anywhere from [s]; not known, so yes, until access is checked. */
private fun HomeState.opensAnother(s: Screen) = !backends.checked || SECTIONS.any { it.first != s && canOpen(it.first) }

/** The rail's sections, their names and icons. */
private val SECTIONS = listOf(
    Triple(Screen.HOME, R.string.nav_home, Icons.Rounded.Home),
    Triple(Screen.DEBLOAT, R.string.tool_debloat, Icons.Rounded.DeleteSweep),
    Triple(Screen.OPTIMIZE, R.string.nav_optimize, Icons.Rounded.Speed),
    Triple(Screen.PERFORMANCE, R.string.tool_performance, Icons.Rounded.Tune),
    Triple(Screen.BATTERY, R.string.nav_battery, Icons.Rounded.BatteryChargingFull),
    Triple(Screen.DEVICE, R.string.nav_device, Icons.Rounded.Build),
)

/**
 * Landscape screens: a 64 dp icon rail, the same as the sibling apps'. While it has focus it widens
 * over the page with the section names. Focus entering it lands on the open section; A opens a
 * section and sends focus into its page, which closes the rail. Sections without access are dimmed
 * and skipped.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SideRail(
    current: Screen,
    hs: HomeState,
    expanded: Boolean,
    onSelect: (Screen) -> Unit,
    page: FocusRequester,
    requesters: Map<Screen, FocusRequester>,
    asked: () -> Boolean,
    enterPage: () -> Unit,
    modifier: Modifier,
) {
    val inputMode = LocalInputModeManager.current
    var chosen by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (expanded) 204.dp else RAIL_WIDTH, tween(if (expanded) 160 else 120), label = "rail")
    LaunchedEffect(current) {
        // Once the picked section is laid out, focus moves into it (D-pad only).
        if (chosen) {
            chosen = false
            withFrameNanos { }
            // Straight to the page's start: a move Right found the nearest control, or none.
            if (inputMode.inputMode == InputMode.Keyboard) enterPage()
        }
    }
    Column(
        modifier
            .fillMaxHeight()
            .width(width)
            .background(if (expanded) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow)
            // Only a D-pad Left enters the rail, onto the open section. Any other way in (the
            // window's first focus search when nothing is focused) goes to the page instead, so the
            // rail does not open by itself; cancelling here would stop that search altogether.
            // A request for a rail item runs this with Enter too (seen on the DS): when the page asked for the
            // rail itself, it lands on the open section instead of bouncing back to the page.
            .focusProperties { enter = { dir -> if (dir == FocusDirection.Left || asked()) requesters.getValue(current) else page } }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SECTIONS.forEach { (target, label, icon) ->
            val on = target == current
            val enabled = hs.canOpen(target)
            val tint = when {
                on -> MaterialTheme.colorScheme.background
                enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
            }
            Row(
                Modifier
                    .focusRing(12, inset = true)
                    .focusRequester(requesters.getValue(target))
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                    // The ring alone marks focus: an accent fill under the accent ring hides it.
                    .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, role = Role.Tab) {
                        // The open section does not change, so nothing would reset [chosen]: move now.
                        if (on) enterPage() else {
                            chosen = true
                            onSelect(target)
                        }
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = stringResource(label), tint = tint, modifier = Modifier.size(24.dp))
                if (width > 120.dp) {
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
                }
            }
        }
        // Why they are dimmed, once.
        if (width > 120.dp && hs.backends.checked && !hs.backends.hasShell) {
            WarnLine(stringResource(R.string.hero_access_none), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

/**
 * Whether a Left move that landed on [to] (from [from], the page shown as [shown], root coordinates)
 * should go into the rail instead. Compose weighs distance, so from a control mid-page it can pick
 * one far off: a button out of view at the page's left edge (Micro Classic Home), or the tile above
 * a button at the same left edge (DS Home). A move that leaves the row for a control out of view, or
 * for one that is not to the left at all, goes to the rail; a visible control to the left (a list
 * beside a detail pane) is a normal move.
 */
internal fun leftGoesToRail(from: androidx.compose.ui.geometry.Rect, to: androidx.compose.ui.geometry.Rect, shown: androidx.compose.ui.geometry.Rect): Boolean {
    if (to == from) return false
    val leavesRow = to.bottom <= from.top || to.top >= from.bottom
    val offPage = to.bottom <= shown.top || to.top >= shown.bottom
    val notLeft = to.right > from.left
    return leavesRow && (offPage || notLeft)
}

