package io.kharcha.nativeapp.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import android.net.Uri
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaHaptic
import io.kharcha.nativeapp.ui.design.KharchaMotion
import io.kharcha.nativeapp.ui.design.composeEasing
import io.kharcha.nativeapp.ui.design.rememberKharchaHaptics
import io.kharcha.nativeapp.ui.design.rememberReducedMotion
import io.kharcha.nativeapp.ui.icons.TabIcons
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState> {
    error("LocalSnackbarHostState not provided")
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val Tabs = listOf(
    Tab("pulse", "Pulse", TabIcons.Pulse),
    Tab("ledger", "Ledger", TabIcons.Ledger),
    Tab("insights", "Insights", TabIcons.Insights),
    Tab("split", "Split", TabIcons.Split),
)

private val TabRoutes: Set<String> = Tabs.mapTo(HashSet()) { it.route }

private fun String?.isTopLevelTabRoute(): Boolean =
    this != null && substringBefore('?') in TabRoutes

private fun isTabTransition(initialRoute: String?, targetRoute: String?): Boolean =
    initialRoute.isTopLevelTabRoute() && targetRoute.isTopLevelTabRoute()

@Composable
fun KharchaAppShell(
    repository: KharchaRepository,
    settingsStore: SettingsStore? = null,
    modifier: Modifier = Modifier,
    isPreviewData: Boolean = false,
    shareDelivery: SharedTextDelivery? = null,
    onShareConsumed: () -> Unit = {},
    openPlan: Boolean = false,
    onOpenPlanConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    // One collection point for privacy mode; screens receive it as a parameter.
    val privacyStore = remember(settingsStore) { PrivacyStore(settingsStore) }
    val stealthFlow = remember(privacyStore) { privacyStore.stealthFlow() }
    val stealth by stealthFlow.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    val systemDark = isSystemInDarkTheme()
    val themeModeFlow = remember(settingsStore) {
        settingsStore?.stringFlow(THEME_MODE_KEY) ?: flowOf(null)
    }
    val themeMode by themeModeFlow.collectAsState(initial = null)
    val darkTheme = resolveDarkTheme(themeMode, systemDark)
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute.isTopLevelTabRoute()
    var showQuickAddOnShell by remember { mutableStateOf(false) }
    var lastTabSwitchMs by remember { mutableLongStateOf(0L) }
    val snackbarHostState = remember { SnackbarHostState() }
    var ledgerBadgeCount by remember(repository) { mutableIntStateOf(0) }
    suspend fun refreshLedgerBadge() {
        ledgerBadgeCount = try {
            withContext(Dispatchers.IO) { repository.needsReviewCount() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            0
        }
    }
    LaunchedEffect(repository) {
        repository.transactionRevisions.collect {
            refreshLedgerBadge()
        }
    }
    // Haptics come from the root KharchaHapticsProvider (MainActivity reads the
    // persisted prefs.hapticsEnabled once); no local re-collection here.
    val haptics = rememberKharchaHaptics()
    val reducedMotion = rememberReducedMotion()
    val enterMillis = KharchaMotion.durationMillis(KharchaMotion.Duration.Medium, reducedMotion)
    val exitMillis = KharchaMotion.durationMillis(KharchaMotion.Duration.Short, reducedMotion)
    val enterEasing = KharchaMotion.Easing.Decelerate.composeEasing
    val exitEasing = KharchaMotion.Easing.Decelerate.composeEasing

    // Each ACTION_SEND delivery opens the intake route exactly once. The
    // screen's session guard + content hash keep re-delivery of the same
    // text from drafting twice.
    LaunchedEffect(shareDelivery) {
        if (shareDelivery != null) {
            navController.navigate("share-intake") { launchSingleTop = true }
        }
    }

    LaunchedEffect(openPlan) {
        if (openPlan) {
            navController.navigate("plan") { launchSingleTop = true }
            onOpenPlanConsumed()
        }
    }

    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
    Scaffold(
        modifier = modifier.semantics { testTagsAsResourceId = true },
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!showBottomBar) return@Scaffold
            KharchaFloatingTabBar(
                tabs = Tabs,
                ledgerBadgeCount = ledgerBadgeCount,
                darkTheme = darkTheme,
                reducedMotion = reducedMotion,
                isSelected = { tab ->
                    currentRoute?.substringBefore('?') == tab.route ||
                        backStackEntry?.destination?.hierarchy?.any { it.route == tab.route } == true
                },
                onSelect = { tab ->
                    val alreadySelected =
                        currentRoute?.substringBefore('?') == tab.route ||
                            backStackEntry?.destination?.hierarchy?.any { it.route == tab.route } == true
                    if (alreadySelected) return@KharchaFloatingTabBar
                    haptics.perform(KharchaHaptic.TabSwitch)
                    navController.navigate(tab.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        },
    ) { paddingValues ->
        // Emil frequency gate: tab switches are 100+/day chores, so they get
        // 0ms (Enter/ExitTransition.None). Pushed stack routes get a brief
        // decelerate enter and faster accelerate exit, collapsed to 0ms when
        // reduced motion is active.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .imePadding(),
        ) {
            if (isPreviewData) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "PREVIEW DATA — not your transactions",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        // Closed route graph: no external URI deep links are registered, and
        // Navigation Compose has no wildcard composable("*") catch-all. All
        // navController.navigate(...) calls target declared routes below, with
        // startDestination = "pulse" as the canonical fallback.
        NavHost(
            navController = navController,
            startDestination = "pulse",
            enterTransition = {
                if (reducedMotion || isTabTransition(initialState.destination.route, targetState.destination.route)) {
                    EnterTransition.None
                } else {
                    fadeIn(tween(enterMillis, easing = enterEasing)) +
                        slideInHorizontally(tween(enterMillis, easing = enterEasing)) { it / 16 }
                }
            },
            exitTransition = {
                if (reducedMotion || isTabTransition(initialState.destination.route, targetState.destination.route)) {
                    ExitTransition.None
                } else {
                    fadeOut(tween(exitMillis, easing = exitEasing))
                }
            },
            popEnterTransition = {
                if (reducedMotion || isTabTransition(initialState.destination.route, targetState.destination.route)) {
                    EnterTransition.None
                } else {
                    fadeIn(tween(enterMillis, easing = enterEasing))
                }
            },
            popExitTransition = {
                if (reducedMotion || isTabTransition(initialState.destination.route, targetState.destination.route)) {
                    ExitTransition.None
                } else {
                    fadeOut(tween(exitMillis, easing = exitEasing)) +
                        slideOutHorizontally(tween(exitMillis, easing = exitEasing)) { it / 16 }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            composable("pulse") {
                PulseRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    onOpenProfile = { navController.navigate("profile") },
                    onOpenReview = { navController.navigate("review") },
                    stealth = stealth,
                    darkTheme = darkTheme,
                    onOpenLedger = {
                        navController.navigate("ledger") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                    onOpenSearch = {
                        navController.navigate("ledger?focusSearch=true") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                    onOpenUnsorted = { navController.navigate("unsorted-walk") },
                    onOpenCalendar = { navController.navigate("calendar") },
                    onOpenAccounts = { navController.navigate("accounts") },
                    onOpenPlan = { navController.navigate("plan") },
                    onOpenReviews = { navController.navigate("reviews") },
                    onOpenUnrecognized = { navController.navigate("unrecognized") },
                    onScanSms = { navController.navigate("settings-sms-checkup") },
                    onToggleTheme = {
                        if (settingsStore != null) {
                            val nextDark = !darkTheme
                            scope.launch {
                                settingsStore.setString(THEME_MODE_KEY, if (nextDark) "dark" else "light")
                            }
                        }
                    },
                    onToggleStealth = {
                        scope.launch {
                            privacyStore.setStealth(!stealth)
                        }
                    },
                    onAddClick = { showQuickAddOnShell = true },
                )
            }
            composable(
                // Every arg is optional: "ledger" still matches, and the
                // Insights drill-down can add a query/category on top.
                route = "ledger?filter={filter}&query={query}&category={category}&focusSearch={focusSearch}",
                arguments = listOf(
                    navArgument("filter") { type = NavType.StringType; defaultValue = "" },
                    navArgument("query") { type = NavType.StringType; defaultValue = "" },
                    navArgument("category") { type = NavType.StringType; defaultValue = "" },
                    navArgument("focusSearch") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                LedgerRoute(
                    repository = repository,
                    stealth = stealth,
                    initialFilter = entry.arguments?.getString("filter")?.takeIf { it.isNotBlank() },
                    initialQuery = entry.arguments?.getString("query"),
                    initialCategory = entry.arguments?.getString("category"),
                    focusSearch = entry.arguments?.getBoolean("focusSearch") == true,
                    onOpenUnsortedWalk = { navController.navigate("unsorted-walk") },
                    settingsStore = settingsStore,
                )
            }
            composable("unsorted-walk") {
                UnsortedWalkRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    stealth = stealth,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("insights") {
                InsightsRoute(
                    repository = repository,
                    stealth = stealth,
                    onOpenShareCard = { period ->
                        navController.navigate("share-card?period=${period.key}")
                    },
                    onOpenLedger = {
                        navController.navigate("ledger") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                    // Category rows filter exactly; merchant rows prefill the
                    // search. Day rows and the "Everything else" aggregate have
                    // no honest ledger filter, so they open the unfiltered list.
                    onOpenLedgerFilter = { filter ->
                        val route = when {
                            filter.key == INSIGHTS_GROUP_AGGREGATE_KEY -> "ledger"
                            filter.groupBy == InsightsGroupBy.CATEGORY ->
                                "ledger?category=${encodeLedgerRouteArg(filter.key)}"
                            filter.groupBy == InsightsGroupBy.MERCHANT &&
                                filter.key != INSIGHTS_UNKNOWN_MERCHANT ->
                                "ledger?query=${encodeLedgerRouteArg(filter.key)}"
                            else -> "ledger"
                        }
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable("split") { SplitRoute(repository, stealth = stealth) }
            composable("profile") {
                ProfileRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    systemDark = isSystemInDarkTheme(),
                    onOpenReview = { navController.navigate("review") },
                    onOpenUnrecognized = { navController.navigate("unrecognized") },
                    onOpenCaptureStatus = { navController.navigate("settings-tracking") },
                    onOpenSmsCheckup = { navController.navigate("settings-sms-checkup") },
                    onOpenRules = { navController.navigate("rules") },
                    onOpenCategories = { navController.navigate("categories") },
                    onOpenLearnedCategories = { navController.navigate("learned-categories") },
                    onOpenPlan = { navController.navigate("plan") },
                    onOpenAchievements = { navController.navigate("achievements") },
                    onOpenCalendar = { navController.navigate("calendar") },
                    onOpenReviews = { navController.navigate("reviews") },
                    onOpenShareCard = { navController.navigate("share-card") },
                    onOpenAccounts = { navController.navigate("accounts") },
                    onOpenNetWorth = { navController.navigate("net-worth") },
                    onOpenImportStatement = { navController.navigate("import-statement") },
                    onOpenBackup = { navController.navigate("backup") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("backup") {
                BackupRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("import-statement") {
                ImportStatementRoute(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    stealth = stealth,
                )
            }
            composable("net-worth") {
                NetWorthRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    stealth = stealth,
                    onOpenAccounts = { navController.navigate("accounts") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = "share-card?period={period}",
                arguments = listOf(
                    navArgument("period") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { entry ->
                ShareCardRoute(
                    repository = repository,
                    initialPeriod = entry.arguments?.getString("period")?.takeIf { it.isNotBlank() },
                    stealth = stealth,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("accounts") {
                AccountsRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    onOpenAccount = { key -> navController.navigate("account/${Uri.encode(key)}") },
                    onBack = { navController.popBackStack() },
                    stealth = stealth,
                )
            }
            composable(
                route = "account/{key}",
                arguments = listOf(navArgument("key") { type = NavType.StringType }),
            ) { entry ->
                AccountDetailRoute(
                    repository = repository,
                    rawKey = entry.arguments?.getString("key"),
                    settingsStore = settingsStore,
                    onBack = { navController.popBackStack() },
                    stealth = stealth,
                )
            }
            composable("rules") {
                RulesRoute(
                    settingsStore = settingsStore,
                    onOpenRule = { ruleId, template ->
                        navController.navigate(
                            "rule-edit?ruleId=${Uri.encode(ruleId.orEmpty())}&template=${Uri.encode(template.orEmpty())}",
                        )
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("categories") {
                CategoriesRoute(
                    settingsStore = settingsStore,
                    repository = repository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("learned-categories") {
                LearnedCategoriesRoute(
                    settingsStore = settingsStore,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("plan") {
                PlanRoute(
                    settingsStore = settingsStore,
                    repository = repository,
                    stealth = stealth,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("achievements") {
                AchievementsRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("calendar") {
                CalendarRoute(
                    repository = repository,
                    stealth = stealth,
                    onBack = { navController.popBackStack() },
                    onOpenDay = {
                        navController.navigate("ledger") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable("reviews") {
                ReviewsRoute(
                    repository = repository,
                    stealth = stealth,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = "rule-edit?ruleId={ruleId}&template={template}",
                arguments = listOf(
                    navArgument("ruleId") { type = NavType.StringType; defaultValue = "" },
                    navArgument("template") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { entry ->
                RuleEditRoute(
                    ruleId = entry.arguments?.getString("ruleId")?.takeIf { it.isNotBlank() },
                    template = entry.arguments?.getString("template")?.takeIf { it.isNotBlank() },
                    settingsStore = settingsStore,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("review") {
                ReviewRoute(
                    repository = repository,
                    settingsStore = settingsStore,
                    onOpenLedger = { reviewOnly ->
                        navController.navigate(if (reviewOnly) "ledger?filter=review" else "ledger")
                    },
                    onOpenUnrecognized = { navController.navigate("unrecognized") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("unrecognized") {
                UnrecognizedRoute(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    stealth = stealth,
                )
            }
            composable("settings-tracking") {
                val context = LocalContext.current
                val source = remember(context) { EngineCaptureStatusSource(context.applicationContext) }
                SettingsTrackingRoute(
                    source = source,
                    onOpenSmsCheckup = { navController.navigate("settings-sms-checkup") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("settings-sms-checkup") {
                val context = LocalContext.current
                val source = remember(context) { EngineSmsCheckupSource(context.applicationContext) }
                SettingsSmsCheckupRoute(
                    source = source,
                    onBack = {
                        if (navController.previousBackStackEntry != null) navController.popBackStack()
                    },
                )
            }
            composable("share-intake") {
                BackHandler {
                    onShareConsumed()
                    if (navController.previousBackStackEntry != null) navController.popBackStack()
                }
                ShareIntakeRoute(
                    repository = repository,
                    sharedText = shareDelivery?.text,
                    stealth = stealth,
                    onDone = {
                        onShareConsumed()
                        if (navController.previousBackStackEntry != null) navController.popBackStack()
                    },
                )
            }
        }
        }
    }
    }
    if (showQuickAddOnShell) {
        QuickAddRoute(
            repository = repository,
            onDismiss = { showQuickAddOnShell = false },
            onSaved = { showQuickAddOnShell = false },
        )
    }
}

/**
 * Floating capsule pill bottom bar for the 4 top-level tabs.
 * Uses [LocalKharchaExtraColors.tabBarBg], hairline border (0dp shadow elevation),
 * and an active accent-tinted pill with `Role.Tab` / `selected` semantics.
 */
@Composable
private fun KharchaFloatingTabBar(
    tabs: List<Tab>,
    ledgerBadgeCount: Int = 0,
    darkTheme: Boolean = false,
    reducedMotion: Boolean = false,
    isSelected: (Tab) -> Boolean,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(percent = 50),
            color = extra.tabBarBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, extra.hairline),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = isSelected(tab)
                    val contentColor = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val pillColor = animateColorAsState(
                        targetValue = if (selected) extra.accentTint else Color.Transparent,
                        animationSpec = tween(
                            durationMillis = KharchaMotion.durationMillis(KharchaMotion.Duration.Short, reducedMotion),
                            easing = KharchaMotion.Easing.Decelerate.composeEasing,
                        ),
                        label = "tabPill",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(percent = 50))
                            .drawBehind { drawRect(pillColor.value) }
                            .selectable(
                                selected = selected,
                                onClick = { onSelect(tab) },
                                role = Role.Tab,
                            )
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(20.dp),
                                )
                                if (tab.route == "ledger" && ledgerBadgeCount > 0) {
                                    val badgeText = if (ledgerBadgeCount > 9) "9+" else ledgerBadgeCount.toString()
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 8.dp, y = (-5).dp)
                                            .sizeIn(minWidth = 16.dp, minHeight = 16.dp)
                                            .clip(CircleShape)
                                            .background(extra.warn)
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = if (darkTheme) Color(0xFF111114) else Color.White,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Honest empty state: wraps at 200% font scale, no fixed heights, no maxLines. */
@Composable
fun ExpressiveEmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.sizeIn(minHeight = 48.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
