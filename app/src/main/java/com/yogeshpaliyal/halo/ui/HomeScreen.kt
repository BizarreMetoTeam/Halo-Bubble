package com.yogeshpaliyal.halo.ui

import com.yogeshpaliyal.halo.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import com.yogeshpaliyal.halo.data.TapAction
import com.yogeshpaliyal.halo.overlay.BubblePalette
import com.yogeshpaliyal.halo.overlay.BubbleCharacter
import com.yogeshpaliyal.halo.data.CustomAvatar
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yogeshpaliyal.halo.data.AppEntry
import com.yogeshpaliyal.halo.data.AppRepository
import com.yogeshpaliyal.halo.data.Folder
import com.yogeshpaliyal.halo.data.Folders
import com.yogeshpaliyal.halo.data.Permissions
import com.yogeshpaliyal.halo.data.Prefs
import com.yogeshpaliyal.halo.data.Languages
import com.yogeshpaliyal.halo.data.MenuStyle
import com.yogeshpaliyal.halo.data.TriggerStyle
import com.yogeshpaliyal.halo.data.Shortcut
import com.yogeshpaliyal.halo.data.ShortcutResult
import com.yogeshpaliyal.halo.data.Shortcuts
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Column
import com.yogeshpaliyal.halo.overlay.NotificationBadges
import com.yogeshpaliyal.halo.overlay.FloatingWindows
import com.yogeshpaliyal.halo.overlay.HaloService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val PRIVACY_POLICY_URL = "https://github.com/yogeshpaliyal/Halo/blob/main/PRIVACY.md"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val res = context.resources
    val repo = remember { AppRepository(context) }
    val running by HaloService.running.collectAsStateWithLifecycle()

    // Re-check permissions every time the user returns from Settings.
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose { }
    }
    val canOverlay = remember(resumeTick) { Permissions.canDrawOverlays(context) }
    val hasUsage = remember(resumeTick) { Permissions.hasUsageAccess(context) }
    var hasNotif by remember(resumeTick) { mutableStateOf(Permissions.hasNotifications(context)) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasNotif = it
    }

    // Bring the bubble back if it was on before (e.g. after an app update).
    LaunchedEffect(canOverlay) {
        if (canOverlay && Prefs.enabled(context) && !running) HaloService.start(context)
    }

    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var appsLoaded by remember { mutableStateOf(false) }
    // Quick actions first, then every app; favourites can hold either. Only needed by the
    // pickers, so it loads in the background and the screen never waits on it.
    LaunchedEffect(resumeTick) {
        apps = withContext(Dispatchers.IO) { repo.quickActions() + repo.launchableApps() }
        appsLoaded = true
    }
    var favorites by remember { mutableStateOf(Prefs.favorites(context)) }
    var foldersVersion by remember { mutableIntStateOf(0) }
    // Favourites are looked up one by one (a handful of apps), not from the full app list,
    // so the card fills in straight away.
    var favoriteCache by remember { mutableStateOf<Map<String, AppEntry>>(emptyMap()) }
    LaunchedEffect(favorites, foldersVersion, resumeTick) {
        val keys = favorites
        val loaded = withContext(Dispatchers.IO) { keys.mapNotNull { repo.entryFor(it) } }
        favoriteCache = favoriteCache + loaded.associateBy { it.key }
    }
    val favoriteEntries = remember(favorites, favoriteCache) { favorites.mapNotNull { favoriteCache[it] } }
    // Folder being created or edited, with its working name and apps.
    var editingFolder by remember { mutableStateOf<Folder?>(null) }
    // Folders are listed in the favourites picker like apps; editing one returns to it.
    var folderEntries by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(foldersVersion, resumeTick) {
        folderEntries = withContext(Dispatchers.IO) { Folders.all(context).mapNotNull { repo.entryFor(it.key) } }
    }
    // Links and app shortcuts the user made. They're offered in every picker that takes items
    // for the dial (favourites, folders, tap gestures), next to quick actions.
    var shortcutsVersion by remember { mutableIntStateOf(0) }
    var shortcutEntries by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(shortcutsVersion, resumeTick) {
        shortcutEntries = withContext(Dispatchers.IO) { repo.shortcuts() }
    }
    val dialItems = remember(shortcutEntries, apps) { shortcutEntries + apps }
    // The link being added (null shortcut) or the shortcut being edited.
    var editingShortcut by remember { mutableStateOf<ShortcutEdit?>(null) }
    var showShortcutSources by remember { mutableStateOf(false) }
    var pendingSourceLabel by rememberSaveable { mutableStateOf("") }
    val backToPickerAfterShortcut = remember { mutableStateOf(false) }
    var backToPicker by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    fun shortcutsChanged() {
        favorites = Prefs.favorites(context)
        shortcutsVersion++
        foldersVersion++ // a deleted shortcut leaves its folders
        if (backToPickerAfterShortcut.value) {
            backToPickerAfterShortcut.value = false
            showPicker = true
        }
    }
    val shortcutLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val outcome = if (result.resultCode == android.app.Activity.RESULT_OK) {
            Shortcuts.saveFromApp(context, result.data, pendingSourceLabel)
        } else {
            ShortcutResult.CANCELLED
        }
        when (outcome) {
            ShortcutResult.ADDED_FAVORITES_FULL -> R.string.shortcut_added_full
            ShortcutResult.HOME_ONLY -> R.string.app_shortcut_home_only
            ShortcutResult.UNSUPPORTED -> R.string.app_shortcut_unsupported
            ShortcutResult.ADDED, ShortcutResult.CANCELLED -> null
        }?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        shortcutsChanged()
    }
    var showRecents by remember { mutableStateOf(Prefs.showRecents(context)) }
    var hiddenRecents by remember { mutableStateOf(Prefs.hiddenRecents(context)) }
    var recentCount by remember { mutableIntStateOf(Prefs.recentCount(context)) }
    var recentWindow by remember { mutableStateOf(Prefs.recentWindow(context)) }
    var hideClosedRecents by remember { mutableStateOf(Prefs.hideClosedRecents(context)) }
    var showHiddenPicker by remember { mutableStateOf(false) }
    // Apps opened by tap / double tap when set to "Open an app".
    var tapAppKey by remember { mutableStateOf(Prefs.tapApp(context)) }
    var doubleTapAppKey by remember { mutableStateOf(Prefs.doubleTapApp(context)) }
    var tapAppEntry by remember { mutableStateOf<AppEntry?>(null) }
    var doubleTapAppEntry by remember { mutableStateOf<AppEntry?>(null) }
    LaunchedEffect(tapAppKey, resumeTick) {
        tapAppEntry = withContext(Dispatchers.IO) { tapAppKey?.let(repo::entryFor) }
    }
    LaunchedEffect(doubleTapAppKey, resumeTick) {
        doubleTapAppEntry = withContext(Dispatchers.IO) { doubleTapAppKey?.let(repo::entryFor) }
    }
    var appPickerFor by remember { mutableStateOf<Int?>(null) }
    var tapAction by remember { mutableStateOf(Prefs.tapAction(context)) }
    var bubbleCharacter by remember { mutableStateOf(Prefs.bubbleCharacter(context)) }
    // Wallpaper colours can change while Halo is in the background.
    remember(resumeTick) { BubblePalette.refresh(context) }
    var bubblePalette by remember { mutableStateOf(Prefs.bubblePalette(context)) }
    var bubbleAnimations by remember { mutableStateOf(Prefs.bubbleAnimations(context)) }
    var bubbleReactions by remember { mutableStateOf(Prefs.bubbleReactions(context)) }
    var dialTheme by remember { mutableStateOf(Prefs.dialTheme(context)) }
    var iconShape by remember { mutableStateOf(Prefs.iconShape(context)) }
    var dialSize by remember { mutableStateOf(Prefs.dialSize(context)) }
    var themedIcons by remember { mutableStateOf(Prefs.themedIcons(context)) }
    var tutorialDone by remember { mutableStateOf(Prefs.tutorialDone(context)) }
    var accessory by remember { mutableStateOf(Prefs.bubbleAccessory(context)) }
    val switches = remember(resumeTick) { Prefs.switchCount(context) }
    var showTutorial by remember { mutableStateOf(false) }
    var avatar by remember { mutableStateOf(CustomAvatar.load(context)) }
    val scope = rememberCoroutineScope()
    // Android's photo picker: no storage permission, and only the chosen photo is shared.
    // Picked photo waiting on the crop screen.
    var cropSource by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = withContext(Dispatchers.IO) { CustomAvatar.decodeForCrop(context, uri) }
                if (bitmap != null) {
                    cropSource = bitmap
                } else {
                    Toast.makeText(context, R.string.avatar_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val onPickPhoto = {
        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    var doubleTapAction by remember { mutableStateOf(Prefs.doubleTapAction(context)) }
    var holdDelay by remember { mutableStateOf(Prefs.holdDelay(context)) }
    var haptics by remember { mutableStateOf(Prefs.haptics(context)) }
    var brightnessSlider by remember { mutableStateOf(Prefs.brightnessSlider(context)) }
    var volumeSlider by remember { mutableStateOf(Prefs.volumeSlider(context)) }
    var volumeOnTop by remember { mutableStateOf(Prefs.volumeOnTop(context)) }
    var hideFullscreen by remember { mutableStateOf(Prefs.hideInFullscreen(context)) }
    var opacity by remember { mutableFloatStateOf(Prefs.bubbleOpacity(context)) }
    var tuckBubble by remember { mutableStateOf(Prefs.tuckBubble(context)) }
    var dualBubble by remember { mutableStateOf(Prefs.dualBubble(context)) }
    var dualWideOnly by remember { mutableStateOf(Prefs.dualBubbleWideOnly(context)) }
    var bubbleSize by remember { mutableStateOf(Prefs.bubbleSize(context)) }
    var hideInApps by remember { mutableStateOf(Prefs.hideInApps(context)) }
    var showHideAppsPicker by remember { mutableStateOf(false) }
    var dots by remember { mutableStateOf(Prefs.notificationDots(context)) }
    var floating by remember { mutableStateOf(Prefs.floatingWindows(context)) }
    var menuStyle by remember { mutableStateOf(Prefs.menuStyle(context)) }
    var trigger by remember { mutableStateOf(Prefs.trigger(context)) }
    // Six on the dial; the scrolling sidebar takes more.
    val maxFavorites = if (trigger == TriggerStyle.HANDLE || menuStyle == MenuStyle.SIDEBAR) {
        Prefs.MAX_SIDEBAR_FAVORITES
    } else {
        Prefs.MAX_FAVORITES
    }
    var sidebarOffset by remember { mutableFloatStateOf(Prefs.sidebarOffset(context)) }
    var sidebarRows by remember { mutableIntStateOf(Prefs.sidebarRows(context)) }
    var sidebarScale by remember { mutableFloatStateOf(Prefs.sidebarScale(context)) }
    var sidebarStyle by remember { mutableStateOf(Prefs.sidebarStyle(context)) }
    var handlePosition by remember { mutableFloatStateOf(Prefs.handlePosition(context)) }
    var handleLength by remember { mutableFloatStateOf(Prefs.handleLength(context)) }
    var handleOnRight by remember { mutableStateOf(Prefs.bubbleOnRight(context)) }
    var language by remember { mutableStateOf(Languages.current(context)) }
    val statusHidden = remember(resumeTick) { HaloService.statusNotificationHidden(context) }
    // The edge handle replaces the bubble: bubble-only settings and the bubble tutorial step aside.
    val handleMode = trigger == TriggerStyle.HANDLE
    val sidebarMode = handleMode || menuStyle == MenuStyle.SIDEBAR
    val floatingAllowed = remember(resumeTick) { FloatingWindows.allowed(context) }
    val openBubbleSettings = {
        runCatching { context.startActivity(FloatingWindows.settingsIntent(context)) }
        Unit
    }
    val dotsAccess = remember(resumeTick) { NotificationBadges.hasAccess(context) }

    val steps = buildList {
        val restrictedHelp: (() -> Unit)? = if (Permissions.mayBeRestricted) {
            { context.startActivity(Permissions.appInfoIntent(context)) }
        } else {
            null
        }
        add(SetupStep(stringResource(R.string.setup_overlay_title), stringResource(R.string.setup_overlay_body), canOverlay, restrictedHelp) {
            context.startActivity(Permissions.overlaySettingsIntent(context))
        })
        add(SetupStep(stringResource(R.string.setup_usage_title), stringResource(R.string.setup_usage_body), hasUsage, restrictedHelp) {
            context.startActivity(Permissions.usageSettingsIntent())
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(SetupStep(stringResource(R.string.setup_notif_title), stringResource(R.string.setup_notif_body), hasNotif) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
    }

    // Menu colours and icon shapes: on the Appearance page, or on home with the edge handle.
    val menuLookCard: @Composable () -> Unit = {
        DialThemeCard(
            theme = dialTheme,
            palette = bubblePalette,
            onTheme = { dialTheme = it; Prefs.setDialTheme(context, it) },
            iconShape = iconShape,
            onIconShape = { iconShape = it; Prefs.setIconShape(context, it) },
            themedIcons = themedIcons,
            onThemedIcons = { themedIcons = it; Prefs.setThemedIcons(context, it) },
            dialSize = dialSize,
            onDialSize = { dialSize = it; Prefs.setDialSize(context, it) },
            showDialSize = !sidebarMode,
        )
    }

    // One card, two places: basics on home, character and colours on their own screen.
    val bubbleCard: @Composable (BubbleSection) -> Unit = { section ->
        BubbleCard(
            section = section,
            character = bubbleCharacter,
            onCharacter = { bubbleCharacter = it; Prefs.setBubbleCharacter(context, it) },
            palette = bubblePalette,
            onPalette = { bubblePalette = it; Prefs.setBubblePalette(context, it) },
            animations = bubbleAnimations,
            onAnimations = { bubbleAnimations = it; Prefs.setBubbleAnimations(context, it) },
            reactions = bubbleReactions,
            onReactions = { bubbleReactions = it; Prefs.setBubbleReactions(context, it) },
            customImage = avatar,
            onPickPhoto = onPickPhoto,
            accessory = accessory,
            switches = switches,
            onAccessory = { accessory = it; Prefs.setBubbleAccessory(context, it) },
            size = bubbleSize,
            onSize = { bubbleSize = it; Prefs.setBubbleSize(context, it) },
            opacity = opacity,
            // Saved as you drag, so the real bubble updates live.
            onOpacity = { opacity = it; Prefs.setBubbleOpacity(context, it) },
            tuck = tuckBubble,
            onTuck = { tuckBubble = it; Prefs.setTuckBubble(context, it) },
            dual = dualBubble,
            onDual = { dualBubble = it; Prefs.setDualBubble(context, it) },
            dualWideOnly = dualWideOnly,
            onDualWideOnly = { dualWideOnly = it; Prefs.setDualBubbleWideOnly(context, it) },
            hideFullscreen = hideFullscreen,
            onHideFullscreen = { hideFullscreen = it; Prefs.setHideInFullscreen(context, it) },
            hiddenAppsCount = hideInApps.size,
            hasUsage = hasUsage,
            onChooseHiddenApps = { showHideAppsPicker = true },
            dots = dots,
            dotsAccess = dotsAccess,
            onDots = { on ->
                dots = on
                Prefs.setNotificationDots(context, on)
                if (on && !dotsAccess) {
                    runCatching { context.startActivity(NotificationBadges.settingsIntent(context)) }
                }
            },
        )
    }

    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    BackHandler(enabled = page != Page.HOME) { page = Page.HOME }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }

    // Each page gets its own collapsing bar so it starts expanded.
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        when (page) {
                            Page.HOME -> stringResource(R.string.app_name)
                            Page.APPEARANCE -> stringResource(R.string.page_appearance)
                        },
                    )
                },
                navigationIcon = {
                    if (page != Page.HOME) {
                        IconButton(onClick = { page = Page.HOME }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                // Pages slide in from the side; going home slides them back out.
                val forward = targetState != Page.HOME
                (slideInHorizontally { w -> if (forward) w / 4 else -w / 4 } + fadeIn()) togetherWith
                    (slideOutHorizontally { w -> if (forward) -w / 4 else w / 4 } + fadeOut())
            },
            label = "page",
        ) { current ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (current) {
                Page.HOME -> {
            item {
                HeroCard(
                    running = running,
                    canOverlay = canOverlay,
                    favorites = favoriteEntries,
                    onToggle = { on ->
                        when {
                            !canOverlay -> context.startActivity(Permissions.overlaySettingsIntent(context))
                            on -> HaloService.start(context, wake = true)
                            else -> HaloService.stop(context)
                        }
                    },
                )
            }
            item {
                AnimatedVisibility(visible = steps.any { !it.done }) {
                    SetupCard(steps)
                }
            }
            item {
                // Once setup is done: offer the practice run until it's been done or dismissed.
                AnimatedVisibility(visible = !tutorialDone && !handleMode && steps.none { !it.done }) {
                    TutorialCard(
                        onStart = { showTutorial = true },
                        onDismiss = { tutorialDone = true; Prefs.setTutorialDone(context) },
                    )
                }
            }
            item {
                FavoritesCard(
                    favorites = favoriteEntries,
                    // The sidebar scrolls, so it takes more favourites: show room for one more.
                    slots = if (maxFavorites > Prefs.MAX_FAVORITES) {
                        ((favoriteEntries.size + 1 + 2) / 3 * 3).coerceIn(Prefs.MAX_FAVORITES, maxFavorites)
                    } else {
                        Prefs.MAX_FAVORITES
                    },
                    onAdd = { showPicker = true },
                    // Removing a folder only frees its slot; it stays in the picker to add back.
                    onRemove = { favorites = Prefs.toggleFavorite(context, it.key) },
                    onMove = { index, delta -> favorites = Prefs.moveFavorite(context, index, delta) },
                    onSwap = { from, to -> favorites = Prefs.swapFavorites(context, from, to) },
                    onEditFolder = { entry ->
                        if (entry.isShortcut) {
                            Shortcuts.get(context, entry.key)?.let { editingShortcut = ShortcutEdit(it) }
                        } else {
                            editingFolder = Folders.get(context, entry.key)
                        }
                    },
                )
            }
            if (handleMode) {
                // No bubble to dress up: just the menu's colours and icons, right here.
                item { Section(stringResource(R.string.menu_look)) { menuLookCard() } }
            } else {
                item {
                    StyleTeaserCard(bubbleCharacter, bubblePalette, avatar, accessory) { page = Page.APPEARANCE }
                }
            }
            item {
                Section(stringResource(R.string.gestures)) {
                GesturesCard(
                    tapAction = tapAction,
                    holdDelay = holdDelay,
                    haptics = haptics,
                    onTapAction = {
                        tapAction = it
                        Prefs.setTapAction(context, it)
                        // Picked "Open an app" with no app yet: ask which one right away.
                        if (it == TapAction.OPEN_APP && tapAppKey == null) appPickerFor = TAP
                    },
                    doubleTapAction = doubleTapAction,
                    onDoubleTapAction = {
                        doubleTapAction = it
                        Prefs.setDoubleTapAction(context, it)
                        if (it == TapAction.OPEN_APP && doubleTapAppKey == null) appPickerFor = DOUBLE_TAP
                    },
                    tapApp = tapAppEntry,
                    doubleTapApp = doubleTapAppEntry,
                    onChooseTapApp = { appPickerFor = TAP },
                    onChooseDoubleTapApp = { appPickerFor = DOUBLE_TAP },
                    onHoldDelay = { holdDelay = it; Prefs.setHoldDelay(context, it) },
                    onHaptics = { haptics = it; Prefs.setHaptics(context, it) },
                    brightnessSlider = brightnessSlider,
                    onBrightnessSlider = { brightnessSlider = it; Prefs.setBrightnessSlider(context, it) },
                    volumeSlider = volumeSlider,
                    onVolumeSlider = { volumeSlider = it; Prefs.setVolumeSlider(context, it) },
                    volumeOnTop = volumeOnTop,
                    onVolumeOnTop = { volumeOnTop = it; Prefs.setVolumeOnTop(context, it) },
                    menuStyle = menuStyle,
                    onMenuStyle = { menuStyle = it; Prefs.setMenuStyle(context, it) },
                    trigger = trigger,
                    onTrigger = { trigger = it; Prefs.setTrigger(context, it) },
                    sidebarOffset = sidebarOffset,
                    onSidebarOffset = { sidebarOffset = it; Prefs.setSidebarOffset(context, it) },
                    sidebarRows = sidebarRows,
                    onSidebarRows = { sidebarRows = it; Prefs.setSidebarRows(context, it) },
                    sidebarScale = sidebarScale,
                    onSidebarScale = { sidebarScale = it; Prefs.setSidebarScale(context, it) },
                    sidebarStyle = sidebarStyle,
                    onSidebarStyle = { sidebarStyle = it; Prefs.setSidebarStyle(context, it) },
                    handlePosition = handlePosition,
                    onHandlePosition = { handlePosition = it; Prefs.setHandlePosition(context, it) },
                    handleLength = handleLength,
                    onHandleLength = { handleLength = it; Prefs.setHandleLength(context, it) },
                    handleOnRight = handleOnRight,
                    onHandleSide = { handleOnRight = it; Prefs.setBubbleOnRight(context, it) },
                )
                }
            }
            item {
                Section(stringResource(R.string.floating_title)) {
                    FloatingWindowsCard(
                        enabled = floating,
                        supported = FloatingWindows.supported,
                        allowed = floatingAllowed,
                        onEnabled = { on ->
                            floating = on
                            Prefs.setFloatingWindows(context, on)
                            // Turned on but bubbles are off for Halo: go straight to that setting.
                            if (on && !floatingAllowed) openBubbleSettings()
                        },
                        onOpenBubbleSettings = openBubbleSettings,
                        onReset = {
                            FloatingWindows.reset(context)
                            Toast.makeText(context, R.string.floating_reset_done, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
            item {
                if (handleMode) {
                    Section(stringResource(R.string.trigger_handle)) { bubbleCard(BubbleSection.EDGE) }
                } else {
                    Section(stringResource(R.string.bubble)) { bubbleCard(BubbleSection.BASICS) }
                }
            }
            item {
                Section(stringResource(R.string.recents_title)) {
                RecentsCard(
                    showRecents = showRecents,
                    onShowRecents = { showRecents = it; Prefs.setShowRecents(context, it) },
                    hiddenCount = hiddenRecents.size,
                    hasUsage = hasUsage,
                    onChooseHidden = { showHiddenPicker = true },
                    recentCount = recentCount,
                    onRecentCount = { recentCount = it; Prefs.setRecentCount(context, it) },
                    recentWindow = recentWindow,
                    onRecentWindow = { recentWindow = it; Prefs.setRecentWindow(context, it) },
                    hideClosed = hideClosedRecents,
                    onHideClosed = { hideClosedRecents = it; Prefs.setHideClosedRecents(context, it) },
                )
                }
            }
            item {
                Section(stringResource(R.string.group_app)) {
                    AppSettingsCard(
                        language = language,
                        onLanguage = { lang ->
                            language = lang
                            Languages.set(context, lang)
                            // Android 13+ restarts the screen itself; before that, do it here.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                (context as? android.app.Activity)?.recreate()
                            }
                        },
                        statusHidden = statusHidden,
                        onStatusSettings = {
                            runCatching { context.startActivity(HaloService.statusNotificationSettings(context)) }
                        },
                    )
                }
            }
            item { PrivateSpaceNote() }
            item { HomeFooter(version, onReplayTutorial = { showTutorial = true }) }
                }

                Page.APPEARANCE -> {
                    item { Section(stringResource(R.string.bubble)) { bubbleCard(BubbleSection.APPEARANCE) } }
                    item { Section(stringResource(if (sidebarMode) R.string.menu_look else R.string.dial_title)) { menuLookCard() } }
                }
            }
        }
        }
    }


    if (showTutorial) {
        TutorialDialog(
            character = bubbleCharacter,
            palette = bubblePalette,
            customImage = avatar,
            tapAction = tapAction,
            doubleTapAction = doubleTapAction,
            onDone = {
                showTutorial = false
                tutorialDone = true
                Prefs.setTutorialDone(context)
            },
        )
    }

    cropSource?.let { source ->
        AvatarCropper(
            source = source,
            onCancel = { cropSource = null },
            onDone = { bitmap, left, top, side ->
                cropSource = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { CustomAvatar.saveCrop(context, bitmap, left, top, side) }
                    if (ok) {
                        avatar = CustomAvatar.load(context)
                        bubbleCharacter = BubbleCharacter.CUSTOM
                        Prefs.setBubbleCharacter(context, BubbleCharacter.CUSTOM)
                    } else {
                        Toast.makeText(context, R.string.avatar_failed, Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }

    if (showHideAppsPicker) {
        // Usage events only cover the personal profile, so offer just those apps.
        AppPickerSheet(
            loading = !appsLoaded,
            apps = apps.filter { it.isApp && !it.isWork },
            selected = hideInApps.toList(),
            onToggle = { hideInApps = Prefs.toggleHideInApp(context, it.packageName) },
            onDismiss = { showHideAppsPicker = false },
            title = stringResource(R.string.hide_in_title),
            limit = null,
            showOrder = false,
            countLabel = { if (it == 0) res.getString(R.string.hide_in_picker_none) else res.getQuantityString(R.plurals.hidden_in_apps, it, it) },
        )
    }

    appPickerFor?.let { which ->
        // One app (or quick action) per gesture: picking one saves it and closes.
        AppPickerSheet(
            loading = !appsLoaded,
            apps = dialItems,
            selected = listOfNotNull(if (which == TAP) tapAppKey else doubleTapAppKey),
            onToggle = { app ->
                if (which == TAP) {
                    tapAppKey = app.key
                    Prefs.setTapApp(context, app.key)
                } else {
                    doubleTapAppKey = app.key
                    Prefs.setDoubleTapApp(context, app.key)
                }
                appPickerFor = null
            },
            onDismiss = { appPickerFor = null },
            title = stringResource(if (which == TAP) R.string.pick_tap_app_title else R.string.pick_double_app_title),
            limit = null,
            showOrder = false,
            countLabel = { res.getString(R.string.pick_one_app) },
        )
    }

    if (showHiddenPicker) {
        // Recents only ever come from the personal profile, so offer just those apps.
        AppPickerSheet(
            loading = !appsLoaded,
            apps = apps.filter { it.isApp && !it.isWork },
            selected = hiddenRecents.toList(),
            onToggle = { hiddenRecents = Prefs.toggleHiddenRecent(context, it.packageName) },
            onDismiss = { showHiddenPicker = false },
            title = stringResource(R.string.hide_recents_title),
            limit = null,
            showOrder = false,
            countLabel = { if (it == 0) res.getString(R.string.hide_recents_pick) else res.getString(R.string.hide_recents_picked, it) },
        )
    }

    editingFolder?.let { folder ->
        val isNew = Folders.get(context, folder.key) == null
        AppPickerSheet(
            loading = !appsLoaded,
            apps = dialItems,
            selected = folder.apps,
            onToggle = { app ->
                val list = folder.apps.toMutableList()
                if (!list.remove(app.key) && list.size < Folders.MAX_APPS) list += app.key
                editingFolder = folder.copy(apps = list)
            },
            onDismiss = {
                // Saved on close. A folder left empty is dropped.
                if (folder.apps.isEmpty()) {
                    if (!isNew) Folders.delete(context, folder.key)
                } else if (!Folders.save(context, folder)) {
                    Toast.makeText(context, R.string.folder_full_toast, Toast.LENGTH_LONG).show()
                }
                favorites = Prefs.favorites(context)
                foldersVersion++
                editingFolder = null
                if (backToPicker) {
                    backToPicker = false
                    showPicker = true
                }
            },
            title = stringResource(if (isNew) R.string.folder_new else R.string.folder_edit),
            limit = Folders.MAX_APPS,
            countLabel = { res.getString(R.string.folder_count, it, Folders.MAX_APPS) },
            header = {
                OutlinedTextField(
                    value = folder.name,
                    onValueChange = { editingFolder = folder.copy(name = it.take(24)) },
                    label = { Text(stringResource(R.string.folder_name)) },
                    placeholder = { Text(stringResource(R.string.folder_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isNew) {
                    TextButton(
                        onClick = {
                            Folders.delete(context, folder.key)
                            // Dismissing with no apps saves nothing.
                            editingFolder = folder.copy(apps = emptyList())
                            favorites = Prefs.favorites(context)
                            foldersVersion++
                            editingFolder = null
                            if (backToPicker) {
                                backToPicker = false
                                showPicker = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    ) {
                        Text(stringResource(R.string.folder_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }

    if (showPicker) {
        AppPickerSheet(
            loading = !appsLoaded,
            apps = folderEntries + shortcutEntries + apps,
            selected = favorites,
            limit = maxFavorites,
            onToggle = { favorites = Prefs.toggleFavorite(context, it.key) },
            onDismiss = { showPicker = false },
            leadingRow = {
                val room = favorites.size < maxFavorites
                Column {
                    NewFolderRow(enabled = room) {
                        showPicker = false
                        backToPicker = true
                        editingFolder = Folders.newFolder()
                    }
                    AddLinkRow(enabled = room) {
                        showPicker = false
                        backToPickerAfterShortcut.value = true
                        editingShortcut = ShortcutEdit(null)
                    }
                    AddAppShortcutRow(enabled = room) {
                        showPicker = false
                        backToPickerAfterShortcut.value = true
                        showShortcutSources = true
                    }
                }
            },
            onEditFolder = { entry ->
                showPicker = false
                if (entry.isShortcut) {
                    backToPickerAfterShortcut.value = true
                    Shortcuts.get(context, entry.key)?.let { editingShortcut = ShortcutEdit(it) }
                } else {
                    backToPicker = true
                    editingFolder = Folders.get(context, entry.key)
                }
            },
        )
    }

    editingShortcut?.let { edit ->
        val shortcut = edit.shortcut
        ShortcutDialog(
            shortcut = shortcut,
            onSaveLink = { label, url ->
                if (!Shortcuts.saveLink(context, shortcut?.id, label, url)) {
                    Toast.makeText(context, R.string.shortcut_added_full, Toast.LENGTH_LONG).show()
                }
                editingShortcut = null
                shortcutsChanged()
            },
            onRename = { label ->
                shortcut?.let { Shortcuts.rename(context, it.key, label) }
                editingShortcut = null
                shortcutsChanged()
            },
            onDelete = {
                shortcut?.let { Shortcuts.delete(context, it.key) }
                editingShortcut = null
                shortcutsChanged()
            },
            onDismiss = {
                editingShortcut = null
                shortcutsChanged()
            },
        )
    }

    if (showShortcutSources) {
        ShortcutSourceSheet(
            onPick = { source ->
                showShortcutSources = false
                pendingSourceLabel = source.label
                try {
                    shortcutLauncher.launch(Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(source.component))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.app_shortcut_unsupported, Toast.LENGTH_SHORT).show()
                    shortcutsChanged()
                } catch (_: SecurityException) {
                    Toast.makeText(context, R.string.app_shortcut_unsupported, Toast.LENGTH_SHORT).show()
                    shortcutsChanged()
                }
            },
            onDismiss = {
                showShortcutSources = false
                shortcutsChanged()
            },
        )
    }
}

/** Wraps the shortcut being edited so "add a new link" (null) is a state of its own. */
private class ShortcutEdit(val shortcut: Shortcut?)

/** Which gesture the single-app picker is choosing for. */
private const val TAP = 0
private const val DOUBLE_TAP = 1
