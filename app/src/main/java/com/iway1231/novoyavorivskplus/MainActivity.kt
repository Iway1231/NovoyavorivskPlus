package com.iway1231.novoyavorivskplus

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Divider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.iway1231.novoyavorivskplus.api.ApiClient
import com.iway1231.novoyavorivskplus.ui.theme.windowBackground
import com.iway1231.novoyavorivskplus.ui.theme.НовояворівськTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DEFAULT_DARK_THEME = true

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(languageConfiguration(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("settings", MODE_PRIVATE)
        ApiClient.initialize(this)
        BackgroundRefreshReceiver.schedule(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        val savedDarkTheme = if (preferences.getBoolean("dark_theme_user_set", false)) {
            preferences.getBoolean("dark_theme", DEFAULT_DARK_THEME)
        } else DEFAULT_DARK_THEME
        applyWindowTheme(savedDarkTheme)
        setContent {
            var darkTheme by remember { mutableStateOf(savedDarkTheme) }
            НовояворівськTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    HomeScreen(darkTheme = darkTheme, onToggleTheme = {
                        darkTheme = !darkTheme
                        applyWindowTheme(darkTheme)
                        preferences.edit().putBoolean("dark_theme", darkTheme).putBoolean("dark_theme_user_set", true).apply()
                    }, onSelectLanguage = { language ->
                        saveLanguage(preferences, language)
                        ElectricityWidget.updateAll(this)
                        recreate()
                    })
                }
            }
        }
    }

    /**
     * The app has a theme of its own, so the window cannot rely on the one of the
     * phone: the screen goes under the system bars and their icons fit its colour.
     * Set on every start, because recreate() may bring back a window that keeps the
     * content between the bars and shows the light window background there.
     */
    private fun applyWindowTheme(darkTheme: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (darkTheme) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.setBackgroundDrawable(windowBackground(darkTheme).toArgb().toDrawable())
    }
}

/** What the list says when no outage is ahead: no known hours do not mean no outages. */
private fun noOutagesAheadText(strings: Strings, section: JsonObject): String {
    val incomplete = section.get("incomplete")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    val status = section.get("status")?.takeIf { it.isJsonPrimitive }?.asString
    return when {
        status == "OFF" -> strings.get(R.string.outage_now)
        section.get("unconfirmed")?.takeIf { it.isJsonPrimitive }?.asBoolean == true -> strings.get(R.string.state_unconfirmed)
        incomplete -> strings.get(R.string.schedule_incomplete)
        status == "ON" -> strings.get(R.string.no_outages_until_midnight)
        else -> strings.get(R.string.schedule_missing)
    }
}

internal fun scheduleSummary(strings: Strings, section: JsonObject?, now: LocalDateTime = LocalDateTime.now(KYIV_ZONE)): String {
    if (section == null) return ""
    if (section.get("source_available")?.takeUnless { it.isJsonNull }?.asBoolean == false) return strings.get(R.string.schedule_missing)
    val date = section.get("date")?.takeUnless { it.isJsonNull }?.asString?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return strings.get(R.string.schedule_not_published)
    val intervals = section.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
        if (!element.isJsonObject) return@mapNotNull null
        val item = element.asJsonObject
        val start = intervalMinute(item.get("from_time")?.takeUnless { it.isJsonNull }?.asString) ?: return@mapNotNull null
        val end = intervalMinute(item.get("to_time")?.takeUnless { it.isJsonNull }?.asString) ?: return@mapNotNull null
        val status = item.get("status")?.takeUnless { it.isJsonNull }?.asString
        if (status == "ON" || end <= start) null else start to end
    }?.sortedBy { it.first }.orEmpty()
    if (intervals.isEmpty()) return noOutagesAheadText(strings, section)
    if (date.isAfter(now.toLocalDate())) {
        val next = intervals.first()
        val nextDateTime = date.atStartOfDay().plusMinutes(next.first.toLong())
        val minutesUntil = Duration.between(now, nextDateTime).toMinutes().toInt()
        return strings.get(R.string.until_outage, formatCountdown(strings, minutesUntil))
    }
    if (date.isBefore(now.toLocalDate())) return strings.get(R.string.schedule_past)
    val minuteNow = now.hour * 60 + now.minute
    val current = intervals.firstOrNull { minuteNow in it.first until it.second }
    val next = current ?: intervals.firstOrNull { it.first > minuteNow }
    if (intervals.any { minuteNow in it.first until it.second && isEndUnknown(section, it.second) }) return strings.get(R.string.outage_now)
    if (current != null) return strings.get(R.string.until_power, formatCountdown(strings, current.second - minuteNow))
    if (next != null) return strings.get(R.string.until_outage, formatCountdown(strings, next.first - minuteNow))
    return noOutagesAheadText(strings, section)
}

private fun formatCountdown(strings: Strings, minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val hours = safe / 60
    val mins = safe % 60
    return when {
        hours > 0 && mins > 0 -> strings.get(R.string.duration_hours_minutes, hours, mins)
        hours > 0 -> strings.get(R.string.duration_hours, hours)
        else -> strings.get(R.string.duration_minutes, mins)
    }
}

// Versions up to 1.0.6 set it after the system question, so whoever answered that is not asked again.
private const val PREF_BACKGROUND_WORK_ASKED = "battery_optimization_prompted"
private const val CACHE_REFRESH_MS = 10 * 60 * 1000L
private const val PRIVACY_POLICY_URL = "https://github.com/Iway1231/NovoyavorivskPlus/blob/main/docs/PRIVACY.md"
private const val LINKEDIN_URL = "https://www.linkedin.com/in/ivan-demian-tuchapets-633083158/?isSelfProfile=true"

@Composable
internal fun HomeScreen(darkTheme: Boolean, onToggleTheme: () -> Unit, api: com.iway1231.novoyavorivskplus.api.PowerApi = ApiClient.api, preferencesName: String = "settings", scheduleNotifications: Boolean = true, onSelectLanguage: (AppLanguage?) -> Unit = {}) {
    val context = LocalContext.current
    val strings = context.strings
    val preferences = remember { context.getSharedPreferences(preferencesName, android.content.Context.MODE_PRIVATE) }
    var savedLocations by remember { mutableStateOf(loadSavedLocations(preferences)) }
    var selectedGroup by remember { mutableStateOf(savedLocations.firstOrNull()?.groupId ?: preferences.getString("naftogaz_group", "2.1") ?: "2.1") }
    var groups by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var home by remember { mutableStateOf<JsonObject?>(null) }
    var powerStatus by remember { mutableStateOf(cachedJson(preferences, "cache_power")) }
    var tomorrowStatus by remember { mutableStateOf(cachedJson(preferences, CACHE_TOMORROW)) }
    var waterStatus by remember { mutableStateOf<JsonObject?>(null) }
    var loadingGroups by remember { mutableStateOf(true) }
    var loadingHome by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<LoadError?>(null) }
    var groupsError by remember { mutableStateOf<LoadError?>(null) }
    var serverRestarting by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var addressDialogOpen by remember { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var gameOpen by rememberSaveable { mutableStateOf(false) }
    var loeDialogOpen by remember { mutableStateOf(false) }
    var selectedAddress by remember { mutableStateOf(savedLocations.firstOrNull()?.address ?: preferences.getString("selected_address", "") ?: "") }
    var showDetails by remember { mutableStateOf(false) }
    var editingLocation by remember { mutableStateOf<SavedLocation?>(null) }
    var nicknameDraft by remember { mutableStateOf("") }
    var namingNewAddress by remember { mutableStateOf(false) }
    var detailLocation by remember { mutableStateOf<SavedLocation?>(null) }
    var now by remember { mutableStateOf(LocalDateTime.now(KYIV_ZONE)) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var worksInBackground by remember { mutableStateOf(isBackgroundWorkAllowed(context)) }
    var backgroundWorkAsked by remember { mutableStateOf(preferences.getBoolean(PREF_BACKGROUND_WORK_ASKED, false)) }
    // It is allowed in the phone settings, so check again after coming back.
    LifecycleResumeEffect(context) {
        worksInBackground = isBackgroundWorkAllowed(context)
        onPauseOrDispose { }
    }
    var newVersion by remember { mutableStateOf(AppUpdate.versionToOffer(context, preferences)) }

    /**
     * Loads an address and returns the failure, if any. The user can open another address
     * while the answer is on its way, so only the address on the screen changes the screen.
     */
    suspend fun loadHome(group: String, address: String = selectedAddress, forceRefresh: Boolean = false, allowNetwork: Boolean = true): LoadError? {
        val cacheId = homeCacheId(group, address)
        fun isShown() = selectedGroup == group && selectedAddress == address
        val onServerRestart = { if (isShown()) serverRestarting = true }
        var known: JsonObject? = null
        var failure: LoadError? = null
        cachedJson(preferences, "cache_home_$cacheId")?.let { cachedHome ->
            val cachedTime = preferences.getLong("cache_home_time_$cacheId", 0L)
            cachedHome.getAsJsonArray("sections")?.firstOrNull {
                it.isJsonObject && it.asJsonObject.get("id")?.asString == "electricity"
            }?.asJsonObject?.let { section ->
                if (cachedTime > 0L) {
                    section.addProperty("_cache_updated_at", cachedTime)
                }
            }
            known = cachedHome
        }
        cachedJson(preferences, "cache_power")?.let { powerStatus = it }
        tomorrowStatus = cachedJson(preferences, CACHE_TOMORROW)
        cachedJson(preferences, "cache_water")?.let { cachedWater ->
            waterStatus = cachedWater
            known?.let { mergeWaterSection(strings, it, cachedWater, address) }
        }
        if (isShown()) {
            home = known
            loadingHome = known == null
            if (allowNetwork) error = null
        }
        val cachedHomeTime = preferences.getLong("cache_home_time_$cacheId", 0L)
        val cacheIsFresh = !forceRefresh && cachedHomeTime > 0L &&
            System.currentTimeMillis() - cachedHomeTime < CACHE_REFRESH_MS
        if (cacheIsFresh) {
            if (isShown()) loadingHome = false
        } else if (allowNetwork) try {
            val freshHome = ApiClient.withTransientRetry(onServerRestart = onServerRestart) {
                api.getHomeFor(group, address)
            }
            val cachedWaterTime = preferences.getLong("cache_water_time", 0L)
            val waterCacheIsFresh = !forceRefresh && cachedWaterTime > 0L &&
                System.currentTimeMillis() - cachedWaterTime < CACHE_REFRESH_MS
            if (!waterCacheIsFresh) {
                runCatching { ApiClient.withTransientRetry { api.getWaterStatus() } }.onSuccess { freshWater ->
                    waterStatus = freshWater
                    preferences.edit().putString("cache_water", freshWater.toString())
                        .putLong("cache_water_time", System.currentTimeMillis()).apply()
                }
            }
            mergeWaterSection(strings, freshHome, waterStatus, address)
            val updatedAt = System.currentTimeMillis()
            electricitySection(freshHome)?.let { section ->
                if (group.startsWith(LOE_PREFIX)) keepKnownLoeSchedule(section, electricitySection(known))
                section.addProperty("_cache_updated_at", updatedAt)
            }
            if (isShown()) home = freshHome
            preferences.edit().remove("cache_home_old_$cacheId")
                .putString("cache_home_$cacheId", freshHome.toString())
                .putLong("cache_home_time_$cacheId", updatedAt)
                .apply()
        } catch (e: CancellationException) {
            // The app went to the background; that is not a failure to show.
            if (isShown()) {
                loadingHome = false
                serverRestarting = false
            }
            throw e
        } catch (e: Exception) {
            failure = loadErrorOf(e)
        }
        val cachedPowerTime = preferences.getLong("cache_power_time", 0L)
        val powerCacheIsFresh = !forceRefresh && cachedPowerTime > 0L &&
            System.currentTimeMillis() - cachedPowerTime < CACHE_REFRESH_MS
        // The request above has just waited for the server, so there is no point in waiting again.
        if (allowNetwork && !powerCacheIsFresh && failure?.affectsAllRequests != true) {
            powerStatus = try {
                val freshPower = ApiClient.withTransientRetry(onServerRestart = onServerRestart) { api.getPowerStatus() }
                preferences.edit().putString("cache_power", freshPower.toString()).putLong("cache_power_time", System.currentTimeMillis()).apply()
                freshPower
            } catch (e: CancellationException) {
                if (isShown()) {
                    loadingHome = false
                    serverRestarting = false
                }
                throw e
            } catch (e: Exception) {
                val powerError = loadErrorOf(e)
                if (powerError == LoadError.SCHEDULE_NOT_PUBLISHED) {
                    // An empty status reads as "no schedule yet", a missing one as a failed check.
                    powerStatus ?: JsonObject()
                } else {
                    // The general status says nothing about Lvivoblenergo addresses.
                    if (failure == null && !group.startsWith(LOE_PREFIX)) failure = powerError
                    powerStatus
                }
            }
            if (failure?.affectsAllRequests != true) {
                refreshTomorrowStatus(preferences, api)
                tomorrowStatus = cachedJson(preferences, CACHE_TOMORROW)
            }
        }
        if (isShown()) {
            if (allowNetwork) {
                error = failure
                serverRestarting = false
            }
            loadingHome = false
        }
        if (scheduleNotifications) OutageNotificationScheduler.rescheduleAll(context, preferences)
        ElectricityWidget.updateAll(context)
        return failure
    }

    suspend fun refreshAllGroups(forceRefresh: Boolean = false) {
        val targets = (listOf(selectedGroup to selectedAddress) + savedLocations.map { it.groupId to it.address })
            .filter { it.first.isNotBlank() }.distinctBy { homeCacheId(it.first, it.second) }
        for ((group, address) in targets) {
            val failure = loadHome(group, address, forceRefresh = forceRefresh)
            // The next address would wait for the same server again.
            if (failure?.affectsAllRequests == true) {
                error = failure
                break
            }
        }
        if (selectedGroup.isNotBlank()) loadHome(selectedGroup, allowNetwork = false)
    }

    suspend fun loadGroups() {
        loadingGroups = true
        groupsError = null
        try {
            groups = ApiClient.withTransientRetry(onServerRestart = { serverRestarting = true }) { api.getNaftogazGroups() }
            preferences.edit().putString("cache_groups", groups.joinToString(prefix = "[", postfix = "]") { it.toString() }).putLong("cache_groups_time", System.currentTimeMillis()).apply()
            if (!selectedGroup.startsWith("loe:") && groups.none { it.get("id")?.asString == selectedGroup } && groups.isNotEmpty()) {
                selectedGroup = groups.first().get("id").asString
                preferences.edit().putString("naftogaz_group", selectedGroup).apply()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            groupsError = loadErrorOf(e)
        } finally {
            loadingGroups = false
            serverRestarting = false
        }
    }

    fun retry(group: String, address: String) {
        scope.launch {
            // Without the groups no Naftogaz address can be added.
            if (groups.isEmpty()) loadGroups()
            if (groupsError?.affectsAllRequests == true && groups.isEmpty()) error = groupsError
            else loadHome(group, address, forceRefresh = true)
        }
    }

    LaunchedEffect(Unit) {
        runCatching { preferences.getString("cache_groups", null)?.let { JsonParser.parseString(it).asJsonArray.map { item -> item.asJsonObject } } }
            .getOrNull()?.let { groups = it }
        // Known hours must not wait for the network.
        loadHome(selectedGroup, allowNetwork = false)
        loadGroups()
        val serverError = groupsError?.takeIf { it.affectsAllRequests }
        // The saved hours are already on the screen; do not wait for the same server twice.
        if (serverError != null) error = serverError else loadHome(selectedGroup)
    }

    if (scheduleNotifications) LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            AppUpdate.check(preferences)
            newVersion = AppUpdate.versionToOffer(context, preferences)
        }
    }

    LaunchedEffect(lifecycleOwner) {
        var firstStart = true
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    now = LocalDateTime.now(KYIV_ZONE)
                    delay(60_000L - (now.second * 1000L + now.nano / 1_000_000))
                }
            }
            // The effect above loads the data when the screen opens.
            if (!firstStart) loadHome(selectedGroup)
            firstStart = false
            while (true) {
                delay(CACHE_REFRESH_MS)
                loadHome(selectedGroup)
            }
        }
    }

    if (gameOpen) {
        ScheduleGameScreen(preferences, onBack = { gameOpen = false })
        return
    }

    detailLocation?.let { location ->
        LocationDetailsScreen(
            location = location,
            home = home,
            powerStatus = powerStatus,
            tomorrowStatus = tomorrowStatus,
            now = now,
            loading = loadingHome,
            error = error,
            serverRestarting = serverRestarting,
            onRetry = { retry(location.groupId, location.address) },
            darkTheme = darkTheme,
            cacheUpdatedAt = detailLocation?.let { item ->
                preferences.getLong("cache_home_time_${homeCacheId(item.groupId, item.address)}", 0L).takeIf { it > 0L }
            },
            onBack = { detailLocation = null; showDetails = false },
            onOpenGame = { gameOpen = true }
        )
        return
    }

        if (menuOpen) {
            MenuScreen(
                darkTheme = darkTheme,
                language = chosenLanguage(preferences),
                onSelectLanguage = onSelectLanguage,
                onBack = { menuOpen = false },
                onSupport = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://send.monobank.ua/jar/8bNZg1fE7A"))) } },
                onAbout = { menuOpen = false; aboutOpen = true },
                onContact = { runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:wanna007pro@gmail.com"))) } },
                onToggleTheme = onToggleTheme,
                onTestNotification = { OutageNotificationReceiver.showTest(context) },
                onRefresh = { scope.launch { refreshAllGroups(forceRefresh = true) } },
                onOpenGame = { gameOpen = true }
            )
            return
        }
        if (aboutOpen) {
            AboutScreen(onBack = { aboutOpen = false; menuOpen = true })
            return
        }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.home_tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                Box(Modifier.size(56.dp).clickable { addressDialogOpen = true }, contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_plus, MaterialTheme.colorScheme.onSurface, 24.dp, stringResource(R.string.add_address))
                }
                Box(Modifier.size(56.dp).clickable { menuOpen = true }, contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_menu, MaterialTheme.colorScheme.onSurface, 24.dp, stringResource(R.string.menu))
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
        newVersion?.let { version ->
            NewVersionCard(
                version = version,
                onOpen = { runCatching { AppUpdate.releasePageIntent()?.let(context::startActivity) } },
                onHide = { AppUpdate.hide(context, preferences, version); newVersion = null }
            )
        }
        if (scheduleNotifications && savedLocations.isNotEmpty() && !worksInBackground && !backgroundWorkAsked) {
            fun onAnswer() {
                preferences.edit().putBoolean(PREF_BACKGROUND_WORK_ASKED, true).apply()
                backgroundWorkAsked = true
            }
            BackgroundWorkCard(onOpen = { onAnswer(); openBackgroundWorkSettings(context) }, onHide = { onAnswer() })
        }
        if (savedLocations.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.my_addresses), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.add_short), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { addressDialogOpen = true })
                    }
                    Spacer(Modifier.height(10.dp))
                    savedLocations.forEach { location ->
                        val locationHome = cachedJson(preferences, "cache_home_${homeCacheId(location.groupId, location.address)}")
                        val locationSection = electricitySection(locationHome)?.let {
                            addressSpecificElectricity(strings, it, powerStatus, location.address, location.groupId, now)
                        }
                        Row(Modifier.fillMaxWidth().clickable {
                            selectedGroup = location.groupId
                            selectedAddress = location.address
                            showDetails = true
                            detailLocation = location
                            scope.launch { loadHome(location.groupId, location.address) }
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (location.address == selectedAddress) "●" else "○", color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.padding(horizontal = 5.dp))
                            Column(Modifier.weight(1f)) {
                                Text(location.displayName(strings), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(strings.displayAddress(location.address), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                val summary = scheduleSummary(strings, locationSection, now)
                                if (summary.isNotBlank()) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                cardNotices(locationSection).filterNot { it.isOver }.forEach { notice ->
                                    Text("${notice.title}: ${notice.hours}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            AppIcon(R.drawable.ic_edit, MaterialTheme.colorScheme.primary, 22.dp, stringResource(R.string.rename_address), Modifier.clickable {
                                editingLocation = location
                                namingNewAddress = false
                                nicknameDraft = location.nickname
                            }.padding(8.dp))
                            AppIcon(R.drawable.ic_close, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp, stringResource(R.string.delete_address), Modifier.clickable {
                                val updated = savedLocations.filterNot { it.address == location.address }
                                savedLocations = updated
                                saveLocations(preferences, updated)
                                if (scheduleNotifications) OutageNotificationScheduler.rescheduleAll(context, preferences)
                                ElectricityWidget.updateAll(context)
                                if (location.address == selectedAddress) {
                                    val next = updated.firstOrNull()
                                    selectedAddress = next?.address.orEmpty()
                                    selectedGroup = next?.groupId ?: selectedGroup
                                    showDetails = false
                                    scope.launch { loadHome(selectedGroup) }
                                }
                            }.padding(8.dp))
                        }
                    }
                }
            }
        }

        if (savedLocations.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(vertical = 42.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).clickable { addressDialogOpen = true }.padding(20.dp)) {
                        AppIcon(R.drawable.ic_plus, MaterialTheme.colorScheme.onSurfaceVariant, 40.dp, stringResource(R.string.add_address))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(stringResource(R.string.add_first_address), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = { addressDialogOpen = true }) { Text(stringResource(R.string.add_address)) }
                }
            }
        }
        if (showDetails && savedLocations.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text(stringResource(R.string.my_address), style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(strings.displayAddress(selectedAddress), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { addressDialogOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.change_address)) }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                        Text(stringResource(R.string.outage_group), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.group_title, displayGroup(strings, selectedGroup)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            AppIcon(if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, MaterialTheme.colorScheme.primary, 18.dp)
                        }
                    }
                    if (expanded) {
                        Spacer(Modifier.height(12.dp))
                        if (loadingGroups) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        else groups.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { item ->
                                    val id = item.get("id")?.asString ?: return@forEach
                                    Button(onClick = {
                                        selectedGroup = id
                                        preferences.edit().putString("naftogaz_group", id).apply()
                                        expanded = false
                                        scope.launch { loadHome(id) }
                                    }, modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (id == selectedGroup) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, contentColor = if (id == selectedGroup) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface),
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text(id) }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
        if (serverRestarting) ServerRestartingText()
        error?.let { LoadErrorCard(it, showingSaved = home != null) { retry(selectedGroup, selectedAddress) } }
        if (loadingHome && home != null) Text(stringResource(R.string.updating_data), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }

    // The address is already saved here, so closing the name dialog does not lose it.
    fun nameNewAddress(address: String) {
        val location = savedLocations.first { it.address == address }
        nicknameDraft = if (location.nickname == address) "" else location.nickname
        namingNewAddress = true
        editingLocation = location
    }

    if (addressDialogOpen) {
        AddressSelectionDialog(
            groups = groups,
            loading = loadingGroups,
            error = groupsError,
            serverRestarting = serverRestarting,
            onRetry = { scope.launch { loadGroups() } },
            onDismiss = { addressDialogOpen = false },
            onLoeRequest = { addressDialogOpen = false; loeDialogOpen = true },
            onAddressSelected = { group, address ->
                selectedGroup = group
                selectedAddress = address
                showDetails = false
                detailLocation = null
                savedLocations = savedLocations.withAddress(group, address, group)
                saveLocations(preferences, savedLocations)
                preferences.edit()
                    .putString("naftogaz_group", group)
                    .putString("selected_address", address)
                    .apply()
                addressDialogOpen = false
                nameNewAddress(address)
                scope.launch { loadHome(group) }
            }
        )
    }

    if (loeDialogOpen) {
        LoeAddressDialog(
            api = api,
            onDismiss = { loeDialogOpen = false },
            onAddressSelected = { group, address, groupLabel ->
                selectedGroup = "loe:" + group
                selectedAddress = address
                showDetails = false
                detailLocation = null
                savedLocations = savedLocations.withAddress("loe:" + group, address, groupLabel)
                saveLocations(preferences, savedLocations)
                preferences.edit().putString("selected_address", address).apply()
                loeDialogOpen = false
                nameNewAddress(address)
                scope.launch { loadHome("loe:" + group) }
            }
        )
    }

    editingLocation?.let { location ->
        AlertDialog(
            onDismissRequest = { editingLocation = null },
            title = { Text(stringResource(if (namingNewAddress) R.string.address_added else R.string.address_name)) },
            text = {
                Column {
                    if (namingNewAddress) {
                        Text(strings.displayAddress(location.address), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                    }
                    OutlinedTextField(
                        value = nicknameDraft,
                        onValueChange = { nicknameDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(if (namingNewAddress) R.string.address_name_optional else R.string.address_name_hint)) },
                        supportingText = if (namingNewAddress) ({ Text(stringResource(R.string.address_name_hint)) }) else null
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val name = nicknameDraft.trim().ifBlank { location.address }
                    savedLocations = savedLocations.map { item ->
                        if (item.address == location.address) item.copy(nickname = name) else item
                    }
                    saveLocations(preferences, savedLocations)
                    if (scheduleNotifications) OutageNotificationScheduler.rescheduleAll(context, preferences)
                    ElectricityWidget.updateAll(context)
                    editingLocation = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                Button(onClick = { editingLocation = null }) { Text(stringResource(if (namingNewAddress) R.string.skip else R.string.cancel)) }
            }
        )
    }
}
@Composable
private fun LoeAddressDialog(
    api: com.iway1231.novoyavorivskplus.api.PowerApi,
    onDismiss: () -> Unit,
    onAddressSelected: (String, String, String) -> Unit
) {
    val strings = LocalContext.current.strings
    var step by remember { mutableStateOf(0) }
    var cities by remember { mutableStateOf<List<String>>(emptyList()) }
    var streets by remember { mutableStateOf<List<String>>(emptyList()) }
    var buildings by remember { mutableStateOf<List<String>>(emptyList()) }
    var city by remember { mutableStateOf("") }
    var street by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var error by remember { mutableStateOf<LoadError?>(null) }
    var serverRestarting by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }

    suspend fun load(request: suspend () -> List<String>): List<String> {
        loading = true
        val values = try {
            ApiClient.withTransientRetry(onServerRestart = { serverRestarting = true }) { request() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = loadErrorOf(e)
            emptyList()
        }
        loading = false
        serverRestarting = false
        return values
    }
    LaunchedEffect(step, attempt) {
        // The previous step may have been left before its list arrived.
        loading = false
        serverRestarting = false
        error = null
        when (step) {
            0 -> if (cities.isEmpty()) cities = load { loeValues(api.getLoeCities(), "cities").filter { it in loeOtgCities }.sorted() }
            1 -> if (streets.isEmpty()) streets = load { loeValues(api.getLoeStreets(city), "streets").sorted() }
            else -> if (buildings.isEmpty()) buildings = load { loeValues(api.getLoeBuildings(city, street), "buildings").sortedWith(buildingComparator) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (step == 0) stringResource(R.string.choose_settlement) else if (step == 1) stringResource(R.string.choose_street) else stringResource(R.string.choose_building)) },
        text = {
            Column {
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.search)) })
                Spacer(Modifier.height(8.dp))
                if (serverRestarting) ServerRestartingText()
                error?.let { LoadErrorCard(it, showingSaved = false) { attempt++ } }
                if (error == null) when (step) {
                    0 -> LazyColumn(Modifier.height(340.dp)) {
                        items(cities.filter { query.isBlank() || it.contains(query, true) }) { item ->
                            Button({ city = item; streets = emptyList(); street = ""; query = ""; step = 1 }, Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(item) }
                        }
                    }
                    1 -> LazyColumn(Modifier.height(340.dp)) {
                        items(streets.filter { query.isBlank() || it.contains(query, true) }) { item ->
                            Button({ street = item; buildings = emptyList(); query = ""; step = 2 }, Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(item) }
                        }
                    }
                    else -> LazyColumn(Modifier.height(340.dp)) {
                        items(buildings.filter { query.isBlank() || it.contains(query, true) }) { item ->
                            Button(onClick = {
                                scope.launch {
                                    val result = runCatching { ApiClient.withTransientRetry { api.lookupLoe(city, street, item) } }.getOrNull()
                                    val loe = result?.get("loe")?.takeIf { it.isJsonObject }?.asJsonObject
                                    val gpv = loe?.get("gpv")?.takeUnless { it.isJsonNull }?.asString
                                    val gav = loe?.get("gav")?.takeUnless { it.isJsonNull }?.asString
                                    val group = result?.get("group")?.takeUnless { it.isJsonNull }?.asString
                                        ?: result?.get("group_id")?.takeUnless { it.isJsonNull }?.asString
                                        ?: result?.get("queue")?.takeUnless { it.isJsonNull }?.asString
                                        ?: gpv
                                        ?: "unknown"
                                    val groupLabel = loeGroupLabel(strings, gpv, gav).ifEmpty { group }
                                    onAddressSelected(group, loeAddressText(city, street, item), groupLabel)
                                }
                            }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(item) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when (step) {
                    0 -> onDismiss()
                    1 -> { city = ""; step = 0; query = "" }
                    else -> { street = ""; buildings = emptyList(); step = 1; query = "" }
                }
            }) { Text(if (step == 0) stringResource(R.string.close) else stringResource(R.string.back)) }
        }
    )
}

@Composable
private fun MenuScreen(
    darkTheme: Boolean,
    language: AppLanguage?,
    onSelectLanguage: (AppLanguage?) -> Unit,
    onBack: () -> Unit,
    onSupport: () -> Unit,
    onAbout: () -> Unit,
    onContact: () -> Unit,
    onToggleTheme: () -> Unit,
    onTestNotification: () -> Unit,
    onRefresh: () -> Unit,
    onOpenGame: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var languageDialogOpen by remember { mutableStateOf(false) }
    if (languageDialogOpen) {
        LanguageDialog(language, onDismiss = { languageDialogOpen = false }, onSelect = {
            languageDialogOpen = false
            if (it != language) onSelectLanguage(it)
        })
    }
    var exactRemindersDialogOpen by remember { mutableStateOf(false) }
    var remindersAreExact by remember { mutableStateOf(OutageNotificationScheduler.canBeExact(context)) }
    // The permission is given in the phone settings, so check again after coming back.
    LifecycleResumeEffect(context) {
        remindersAreExact = OutageNotificationScheduler.canBeExact(context)
        onPauseOrDispose { }
    }
    var backgroundWorkDialogOpen by remember { mutableStateOf(false) }
    var worksInBackground by remember { mutableStateOf(isBackgroundWorkAllowed(context)) }
    LifecycleResumeEffect(context) {
        worksInBackground = isBackgroundWorkAllowed(context)
        onPauseOrDispose { }
    }
    if (backgroundWorkDialogOpen) {
        PhoneSettingDialog(R.string.background_work_title, R.string.background_work_text, onDismiss = { backgroundWorkDialogOpen = false }, onOpenSettings = {
            backgroundWorkDialogOpen = false
            openBackgroundWorkSettings(context)
        })
    }
    if (exactRemindersDialogOpen) {
        PhoneSettingDialog(R.string.exact_reminders_title, R.string.exact_reminders_text, onDismiss = { exactRemindersDialogOpen = false }, onOpenSettings = {
            exactRemindersDialogOpen = false
            openExactAlarmSettings(context)
        })
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BackArrowButton(onBack, Modifier.padding(end = 18.dp))
            Text(stringResource(R.string.menu), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MenuActionCard(MenuIconType.SUPPORT, stringResource(R.string.menu_support), MaterialTheme.colorScheme.primary, onSupport)
            MenuActionCard(MenuIconType.ABOUT, stringResource(R.string.menu_about), MaterialTheme.colorScheme.onSurfaceVariant, onAbout)
            MenuActionCard(MenuIconType.CONTACT, stringResource(R.string.menu_contact), MaterialTheme.colorScheme.onSurfaceVariant, onContact)
            MenuActionCard(MenuIconType.THEME, if (darkTheme) stringResource(R.string.menu_theme_light) else stringResource(R.string.menu_theme_dark), MaterialTheme.colorScheme.primary, onToggleTheme, darkTheme)
            MenuActionCard(MenuIconType.LANGUAGE, stringResource(R.string.menu_language), MaterialTheme.colorScheme.onSurfaceVariant, { languageDialogOpen = true })
            if (!remindersAreExact) {
                MenuActionCard(MenuIconType.REMINDERS, stringResource(R.string.exact_reminders_title), MaterialTheme.colorScheme.primary, { exactRemindersDialogOpen = true })
            }
            if (!worksInBackground) {
                MenuActionCard(MenuIconType.BACKGROUND_WORK, stringResource(R.string.background_work_title), MaterialTheme.colorScheme.primary, { backgroundWorkDialogOpen = true })
            }
            MenuActionCard(MenuIconType.TEST, stringResource(R.string.menu_test_notification), MaterialTheme.colorScheme.onSurfaceVariant, onTestNotification)
            MenuActionCard(MenuIconType.REFRESH, stringResource(R.string.menu_refresh), MaterialTheme.colorScheme.onSurfaceVariant, onRefresh)
            if (GAME_IN_MENU) {
                MenuActionCard(MenuIconType.GAME, stringResource(R.string.game_title), MaterialTheme.colorScheme.onSurfaceVariant, onOpenGame)
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.developer), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(R.string.developer_name),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LINKEDIN_URL))) }
                }
            )
        }
    }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    runCatching {
        context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
    }
}

private fun isBackgroundWorkAllowed(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

/** Opens the list of all apps: Google Play does not let this app ask for itself directly. */
private fun openBackgroundWorkSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
}

@Composable
private fun PhoneSettingDialog(title: Int, text: Int, onDismiss: () -> Unit, onOpenSettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text)) },
        confirmButton = { Button(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun LanguageDialog(selected: AppLanguage?, onDismiss: () -> Unit, onSelect: (AppLanguage?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_language)) },
        text = {
            Column(Modifier.selectableGroup()) {
                (listOf(null) + AppLanguage.entries).forEach { language ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = language == selected, role = Role.RadioButton, onClick = { onSelect(language) })
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = language == selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(language?.nativeName ?: stringResource(R.string.language_system), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
internal fun BackArrowButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val backLabel = stringResource(R.string.back)
    Box(modifier = modifier.size(48.dp).semantics { contentDescription = backLabel }.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        AppIcon(R.drawable.ic_back, MaterialTheme.colorScheme.onSurface, 24.dp)
    }
}

/** One of the app's own single-colour icons (res/drawable/ic_*.xml), painted in [tint]. */
@Composable
internal fun AppIcon(icon: Int, tint: Color, size: Dp, description: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), contentDescription = description, tint = tint, modifier = modifier.size(size))
}

private enum class MenuIconType { SUPPORT, ABOUT, CONTACT, THEME, LANGUAGE, REMINDERS, BACKGROUND_WORK, TEST, REFRESH, GAME }

@Composable
private fun MenuActionCard(
    icon: MenuIconType,
    title: String,
    iconColor: Color,
    onClick: () -> Unit,
    darkTheme: Boolean = false
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            MenuIcon(icon, iconColor, darkTheme)
        }
        Spacer(Modifier.width(16.dp))
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            color = if (icon == MenuIconType.SUPPORT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun MenuIcon(type: MenuIconType, color: Color, darkTheme: Boolean) {
    val infinite = rememberInfiniteTransition(label = "menu-icon-animation")
    val pulse by infinite.animateFloat(
        initialValue = 1f, targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "menu-icon-pulse"
    )
    val floatOffset by infinite.animateFloat(
        initialValue = 0f, targetValue = -2f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "menu-icon-float"
    )
    val spin by infinite.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2600)), label = "menu-icon-spin"
    )
    val rotation by animateFloatAsState(
        targetValue = if (type == MenuIconType.THEME && darkTheme) 360f else 0f,
        animationSpec = tween(420), label = "theme-icon-rotation"
    )
    val drawable = when (type) {
        MenuIconType.SUPPORT -> R.drawable.ic_hryvnia
        MenuIconType.ABOUT -> R.drawable.ic_about
        MenuIconType.CONTACT -> R.drawable.ic_mail
        MenuIconType.THEME -> if (darkTheme) R.drawable.ic_moon else R.drawable.ic_sun
        MenuIconType.LANGUAGE -> R.drawable.ic_globe
        MenuIconType.REMINDERS -> R.drawable.ic_clock
        MenuIconType.BACKGROUND_WORK -> R.drawable.ic_bolt
        MenuIconType.TEST -> R.drawable.ic_bell
        MenuIconType.REFRESH -> R.drawable.ic_refresh
        MenuIconType.GAME -> R.drawable.ic_game
    }
    val pulses = type == MenuIconType.SUPPORT || type == MenuIconType.ABOUT || type == MenuIconType.TEST
    AppIcon(drawable, color, 28.dp, modifier = Modifier.graphicsLayer {
        translationY = if (type == MenuIconType.CONTACT) floatOffset else 0f
        rotationZ = when (type) {
            MenuIconType.REFRESH -> spin
            MenuIconType.THEME -> rotation
            else -> 0f
        }
        scaleX = if (pulses) pulse else 1f
        scaleY = if (pulses) pulse else 1f
    })
}
@Composable
private fun AboutScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .statusBarsPadding().navigationBarsPadding()
            .padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackArrowButton(onBack, Modifier.padding(end = 18.dp))
            Spacer(Modifier.weight(1f))
            Text("↥", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(62.dp))
        Text(stringResource(R.string.menu_about), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(28.dp))
        Text(
            stringResource(R.string.about_purpose),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.about_accuracy),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.about_independence), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.about_coverage), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        LinkText(stringResource(R.string.source_naftogaz), "https://t.me/s/nya_merezhi")
        LinkText(stringResource(R.string.source_loe), "https://poweron.loe.lviv.ua/")
        LinkText(stringResource(R.string.source_water), "https://t.me/s/vodocanal_nya")
        Spacer(Modifier.height(16.dp))
        LinkText(stringResource(R.string.privacy_policy), PRIVACY_POLICY_URL)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.about_slogan), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.developer_value, stringResource(R.string.developer_name)), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.linkedin.com/in/ivan-demian-tuchapets-633083158/?isSelfProfile=true"))) } })
    }
}

@Composable
private fun LinkText(text: String, url: String) {
    val context = LocalContext.current
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.fillMaxWidth()
            .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            .padding(vertical = 12.dp)
    )
}

@Composable
internal fun NewVersionCard(version: String, onOpen: () -> Unit, onHide: () -> Unit) = OfferCard(
    stringResource(R.string.update_available, version), stringResource(R.string.update_card_text), stringResource(R.string.update_open), onOpen, onHide
)

@Composable
internal fun BackgroundWorkCard(onOpen: () -> Unit, onHide: () -> Unit) = OfferCard(
    stringResource(R.string.background_work_title), stringResource(R.string.background_work_text), stringResource(R.string.open_settings), onOpen, onHide
)

@Composable
private fun OfferCard(title: String, text: String, action: String, onOpen: () -> Unit, onHide: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onHide) { Text(stringResource(R.string.update_later)) }
                TextButton(onClick = onOpen) { Text(action, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun ServerRestartingText() {
    Text(stringResource(R.string.server_restarting), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun LoadErrorCard(error: LoadError, showingSaved: Boolean, onRetry: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(error.message), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            if (showingSaved) Text(stringResource(R.string.error_showing_saved), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.retry), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onRetry))
        }
    }
}

@Composable
private fun LocationDetailsScreen(
    location: SavedLocation,
    home: JsonObject?,
    powerStatus: JsonObject?,
    tomorrowStatus: JsonObject?,
    now: LocalDateTime,
    loading: Boolean,
    error: LoadError?,
    serverRestarting: Boolean,
    onRetry: () -> Unit,
    darkTheme: Boolean,
        cacheUpdatedAt: Long?,
    onBack: () -> Unit,
    onOpenGame: () -> Unit
) {
    val strings = LocalContext.current.strings
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 104.dp, start = 20.dp, end = 20.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text(location.displayName(strings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(strings.displayAddress(location.address), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Text(stringResource(R.string.outage_group), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(loeGroupTitle(strings, electricitySection(home)).takeIf { location.isLoe } ?: stringResource(R.string.group_title, displayGroup(strings, location.groupLabel)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        if (loading && home == null) {
            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        home?.getAsJsonArray("sections")?.forEach { element ->
            val source = element.asJsonObject
            val section = if (source.get("id")?.asString == "electricity") {
                addressSpecificElectricity(strings, source, powerStatus, location.address, location.groupId, now).also {
                    cacheUpdatedAt?.let { timestamp -> it.addProperty("_cache_updated_at", timestamp) }
                }
            } else source
            val tomorrow = if (section === source) null
                else tomorrowElectricity(strings, source, tomorrowStatus, section, location.address, location.groupId, now)
            ServiceCard(section, darkTheme, now.toLocalDate(), tomorrow, onOpenGame)
        }
        if (serverRestarting) ServerRestartingText()
        error?.let { LoadErrorCard(it, showingSaved = home != null, onRetry) }
    }
        BackArrowButton(onBack, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 12.dp, top = 8.dp))
    }
}
/** An address without a name of its own is named by the address itself. */
internal fun SavedLocation.displayName(strings: Strings): String =
    if (nickname == address) strings.displayAddress(address) else nickname

private fun displayStreetName(value: String): String = value.replace(Regex("^І\\.\\s*Франка$", RegexOption.IGNORE_CASE), "Івана Франка")

private val AddressChoice.streetLabel: String
    get() = displayStreetName(label.substringAfter(", ", label))

private val loeOtgCities = setOf(
    "Новояворівськ", "Шкло", "Прилбичі", "Стені", "Кам’янобрід", "Добростани",
    "Стадники", "Солиги", "Когути", "Воля-Добростанська", "Старичі",
    "Воля-Старицька", "Мужиловичі", "Чолгині", "Рулево", "Терновиця",
    "Качмарі", "Молошковичі", "Бердихів", "Підлуби", "Кертинів", "Нагачів"
)

private fun loeValues(element: JsonElement?, key: String): List<String> {
    val source = when {
        element == null || element.isJsonNull -> null
        element.isJsonArray -> element.asJsonArray
        element.isJsonObject -> element.asJsonObject.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
        else -> null
    } ?: return emptyList()
    return source.mapNotNull { item ->
        when {
            item.isJsonPrimitive -> item.asString
            item.isJsonObject -> item.asJsonObject.get("name")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("label")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("building")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("number")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("house")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("value")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("street_name")?.takeUnless { it.isJsonNull }?.asString
                ?: item.asJsonObject.get("city_name")?.takeUnless { it.isJsonNull }?.asString
            else -> null
        }
    }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
}

@Composable
private fun AddressSelectionDialog(
    groups: List<JsonObject>,
    loading: Boolean,
    error: LoadError?,
    serverRestarting: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onLoeRequest: () -> Unit = {},
    onAddressSelected: (String, String) -> Unit
) {
    var step by remember { mutableStateOf(0) }
    var placeQuery by remember { mutableStateOf("") }
    var streetQuery by remember { mutableStateOf("") }
    var selectedPlace by remember { mutableStateOf<String?>(null) }
    var selectedChoice by remember { mutableStateOf<AddressChoice?>(null) }
    // The groups to choose from and the address, when the operator lists it in several groups.
    var unclearAddress by remember { mutableStateOf<Pair<List<String>, String>?>(null) }
    fun select(groupIds: List<String>, address: String) {
        if (groupIds.size > 1) unclearAddress = groupIds to address
        else groupIds.firstOrNull()?.let { onAddressSelected(it, address) }
    }
    val choices = remember(groups) {
        addressChoices(groups)
    }
    val places = choices.map { it.label.substringBefore(", ").trim() }.distinct().sorted()
    val currentPlace = selectedPlace
    val placeChoices = choices.filter { it.label.substringBefore(", ").trim() == currentPlace }
    val filteredPlaces = places.filter { placeQuery.isBlank() || it.contains(placeQuery.trim(), ignoreCase = true) }
    val filteredStreets = placeChoices.filter { choice ->
        streetQuery.isBlank() || displayStreetName(choice.label.substringAfter(", ", choice.label)).contains(streetQuery.trim(), ignoreCase = true)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (unclearAddress != null) stringResource(R.string.choose_group) else when (step) {
                0 -> stringResource(R.string.choose_settlement)
                1 -> stringResource(R.string.choose_street_or_settlement)
                else -> stringResource(R.string.choose_building)
            })
        },
        text = {
            Column {
                val unclear = unclearAddress
                if (unclear != null) {
                    val (groupIds, address) = unclear
                    Text(stringResource(R.string.address_in_several_groups, address), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    groupIds.forEach { groupId ->
                        Button(onClick = { onAddressSelected(groupId, address) }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(stringResource(R.string.group_title, groupId))
                        }
                    }
                } else when (step) {
                    0 -> {
                        Button(onClick = onLoeRequest, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_loe_address)) }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(value = placeQuery, onValueChange = { placeQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.settlement_name)) })
                        Spacer(Modifier.height(8.dp))
                        if (groups.isEmpty() && loading) {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                            if (serverRestarting) ServerRestartingText()
                        } else if (groups.isEmpty() && error != null) LoadErrorCard(error, showingSaved = false, onRetry)
                        else if (filteredPlaces.isEmpty()) Text(stringResource(R.string.settlement_not_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else LazyColumn(modifier = Modifier.height(340.dp)) {
                            items(filteredPlaces) { place ->
                                Button(onClick = {
                                    val placeChoices = choices.filter { it.label.substringBefore(", ").trim() == place }
                                    val placeOnlyGroups = placeChoices.filter { choice ->
                                        choice.buildings.isEmpty() && choice.label.trim() == place.trim()
                                    }
                                    if (placeOnlyGroups.isNotEmpty() && placeOnlyGroups.size == placeChoices.size) {
                                        select(placeOnlyGroups.flatMap { it.groupIds }.distinct(), place)
                                    } else {
                                        selectedPlace = place
                                        step = 1
                                        streetQuery = ""
                                    }
                                }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(place) }
                            }
                        }
                    }
                    1 -> {
                        Text(stringResource(R.string.settlement_value, currentPlace ?: ""), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(value = streetQuery, onValueChange = { streetQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.street_or_address)) })
                        Spacer(Modifier.height(8.dp))
                        if (filteredStreets.isEmpty()) Text(stringResource(R.string.address_not_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else LazyColumn(modifier = Modifier.height(340.dp)) {
                            items(filteredStreets, key = { it.label }) { choice ->
                                val street = choice.label.substringAfter(", ", choice.label)
                                Button(onClick = {
                                    if (choice.buildings.isEmpty()) select(choice.groupIds, choice.streetLabel)
                                    else { selectedChoice = choice; step = 2 }
                                }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    val streetName = displayStreetName(street)
                                    Text(if (choice.buildings.isEmpty()) streetName else stringResource(R.string.street_choose_building, streetName))
                                }
                            }
                        }
                    }
                    else -> {
                        Text(selectedChoice?.streetLabel ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        val choice = selectedChoice
                        if (choice == null) Text(stringResource(R.string.choose_address_again))
                        else choice.buildings.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { building ->
                                    Button(onClick = { select(choice.groupsOf(building), "${choice.streetLabel}, буд. $building") }, modifier = Modifier.weight(1f)) { Text(building) }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                if (unclearAddress != null) Button(onClick = { unclearAddress = null }) { Text(stringResource(R.string.back)) }
                else if (step > 0) Button(onClick = { step -= 1 }) { Text(stringResource(R.string.back)) }
                Button(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        }
    )
}
internal fun normalizeAddress(value: String): String = value
    .lowercase(Locale.ROOT)
    .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

@Composable
internal fun ServiceCard(section: JsonObject, darkTheme: Boolean, today: LocalDate = LocalDate.now(KYIV_ZONE), tomorrow: JsonObject? = null, onOpenGame: () -> Unit = {}) {
    val id = section.get("id")?.asString.orEmpty()
    val label = when (id) {
        "electricity" -> stringResource(R.string.service_electricity)
        "water" -> stringResource(R.string.service_water)
        else -> section.get("label")?.asString ?: stringResource(R.string.service)
    }
    val title = section.get("title")?.asString ?: stringResource(R.string.no_data)
    val subtitle = section.get("subtitle")?.asString.orEmpty()
    val status = section.get("status")?.asString
    val isOn = status == "ON"
    val isOff = status == "OFF"
    val statusAccent = when {
        isOn -> Color(0xFF218653)
        isOff && darkTheme -> MaterialTheme.colorScheme.primary
        isOff -> Color(0xFFC64C43)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusBackground = when {
        isOn -> Color(0xFFE7F6EE)
        isOff && darkTheme -> Color(0xFF382512)
        isOff -> Color(0xFFFFECEA)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val notices = cardNotices(section)
    val availabilityLabel = when {
        isOff && notices.any { it.isOngoing && !it.isPossible } -> notices.first { it.isOngoing && !it.isPossible }.title
        isOn -> stringResource(R.string.service_available)
        isOff -> stringResource(R.string.service_outage)
        else -> stringResource(R.string.service_unknown)
    }
    val statusPill = when {
        isOn -> stringResource(R.string.pill_on)
        isOff -> stringResource(R.string.pill_off)
        else -> "—"
    }
    val accent = if (id == "water") Color(0xFF3187E8) else Color(0xFFFFB42B)
    val pale = if (id == "water") Color(0xFFEAF4FF) else Color(0xFFFFF6E4)
    val iconBackground = if (darkTheme) {
        if (id == "water") Color(0xFF17324E) else Color(0xFF44351D)
    } else pale
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(iconBackground, CircleShape).then(if (id == "electricity") Modifier.opensGame(onOpenGame) else Modifier), contentAlignment = Alignment.Center) {
                    AppIcon(if (id == "water") R.drawable.ic_drop else R.drawable.ic_bolt, accent, 26.dp)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text(availabilityLabel, style = MaterialTheme.typography.bodySmall, color = statusAccent)
                }
                Box(Modifier.background(statusBackground, RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 6.dp)) {
                    Text(statusPill, color = statusAccent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(16.dp))
            Divider(color = MaterialTheme.colorScheme.surfaceVariant)
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            section.get("change_text")?.takeIf { it.isJsonPrimitive }?.asString?.let { change ->
                Spacer(Modifier.height(4.dp))
                Text(change, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            notices.forEach { NoticeBox(it) }
            if (id == "electricity") {
                Spacer(Modifier.height(14.dp))
                WeeklySchedule(section, tomorrow, today, section.get("_cache_updated_at")?.takeUnless { it.isJsonNull }?.asLong)
            }
        }
    }
}

/** An accident or repair works with the reason, in the words of the operator. */
@Composable
private fun NoticeBox(notice: NoticeText) {
    val background = if (notice.isOver) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer
    val color = if (notice.isOver) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onErrorContainer
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().background(background, RoundedCornerShape(14.dp)).padding(14.dp)) {
        Text(notice.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color)
        Text(notice.hours, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = color)
        notice.reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = color) }
        if (notice.isPossible && !notice.isOver) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.notice_possible), style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}

/** With an unknown end the outage has no last hour, and the time after it is unknown too. */
private data class SchedulePeriod(
    val startMinutes: Int,
    val endMinutes: Int,
    val isOutage: Boolean,
    val isEndKnown: Boolean = true
)

@Composable
private fun WeeklySchedule(mainSection: JsonObject, tomorrow: JsonObject?, today: LocalDate, updatedAt: Long? = null) {
    val dateValue = mainSection.get("date")?.takeUnless { it.isJsonNull }?.asString
    val mainDate = remember(dateValue) {
        dateValue?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }
    val anchorDate = initialScheduleDay(mainDate, today)
    var selectedDate by remember(anchorDate) { mutableStateOf(anchorDate) }
    val tomorrowDate = tomorrow?.scheduleDate()?.takeIf { it.isAfter(today) }
    val weekDays = scheduleDays(anchorDate, tomorrowDate)
    val section = if (tomorrow != null && selectedDate == tomorrowDate) tomorrow else mainSection
    val scheduleDate = if (section === tomorrow) tomorrowDate else mainDate
    val strings = LocalContext.current.strings
    val dayNames = stringArrayResource(R.array.weekdays_short)

    Text(stringResource(R.string.schedule_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        weekDays.forEach { day ->
            val selected = day == selectedDate
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                    .clickable { selectedDate = day }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(dayNames[day.dayOfWeek.value - 1], style = MaterialTheme.typography.labelSmall, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    updatedAt?.let {
        Text(stringResource(R.string.schedule_updated, formatUpdatedAt(it) ?: stringResource(R.string.time_unknown)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }


    if (section.get("source_available")?.takeUnless { it.isJsonNull }?.asBoolean == false) {
        Text(stringResource(R.string.schedule_missing), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }

    if (scheduleDate == null || selectedDate != scheduleDate) {
        Text(
            if (scheduleDate == null) stringResource(R.string.schedule_missing)
            else stringResource(R.string.schedule_day_not_published),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    val intervals = section.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
    val outages = intervals?.mapNotNull { element ->
        if (!element.isJsonObject) return@mapNotNull null
        val interval = element.asJsonObject
        val start = intervalMinute(interval.get("from_time")?.takeUnless { it.isJsonNull }?.asString) ?: return@mapNotNull null
        val end = intervalMinute(interval.get("to_time")?.takeUnless { it.isJsonNull }?.asString) ?: return@mapNotNull null
        if (end <= start) return@mapNotNull null
        val state = interval.get("status")?.takeUnless { it.isJsonNull }?.asString
        SchedulePeriod(start, end, isOutage = state != "ON", isEndKnown = !isEndUnknown(section, end))
    }.orEmpty().sortedBy { it.startMinutes }

    if (outages.isEmpty()) {
        val message = when {
            // The state of a later day is unknown even when its schedule is not.
            section.get("status")?.takeUnless { it.isJsonNull }?.asString == "UNKNOWN" &&
                section.get("has_schedule")?.asBoolean != true -> stringResource(R.string.schedule_unknown_address)
            intervals == null || intervals.size() > 0 -> stringResource(R.string.schedule_missing)
            else -> stringResource(R.string.schedule_day_no_outages)
        }
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }

    val incomplete = section.get("incomplete")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    if (incomplete) {
        Text(stringResource(R.string.schedule_incomplete), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    val periods = mutableListOf<SchedulePeriod>()
    var cursor = 0
    var endKnown = true
    outages.forEach { outage ->
        val start = outage.startMinutes.coerceIn(0, 1440)
        val end = outage.endMinutes.coerceIn(0, 1440)
        if (start > cursor) periods += SchedulePeriod(cursor, start, isOutage = false, isEndKnown = endKnown)
        if (end > cursor) {
            periods += SchedulePeriod(maxOf(cursor, start), end, outage.isOutage, outage.isEndKnown)
            cursor = end
            endKnown = outage.isEndKnown
        }
    }
    if (cursor < 1440) periods += SchedulePeriod(cursor, 1440, isOutage = false, isEndKnown = endKnown)

    periods.forEach { period ->
        val unknown = !period.isOutage && (incomplete || !period.isEndKnown)
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        period.isOutage -> stringResource(R.string.power_outage)
                        unknown -> stringResource(R.string.period_unknown)
                        else -> stringResource(R.string.power_expected)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (period.isOutage || unknown) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                )
                Text(
                    if (period.isOutage && !period.isEndKnown) stringResource(R.string.notice_end_unknown, formatMinute(period.startMinutes))
                    else "${formatMinute(period.startMinutes)}–${formatMinute(period.endMinutes)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (period.isOutage || unknown) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary
                )
            }
            if (period.isEndKnown) outageDuration(strings, period.startMinutes, period.endMinutes)?.let { duration ->
                Text(duration, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun displayGroup(strings: Strings, group: String): String {
    val value = group.removePrefix("loe:")
    if (value == group && value != "unknown") return group
    return if (value == "unknown") strings.get(R.string.group_unknown) else strings.get(R.string.group_hourly, value)
}

private fun formatUpdatedAt(timestamp: Long): String? {
    return runCatching {
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
    }.getOrNull()
}

private fun intervalMinute(value: String?): Int? {
    return intervalMinuteValue(value)
}

private fun formatMinute(value: Int): String {
    if (value >= 1440) return "23:59"
    return "%02d:%02d".format(Locale.ROOT, value / 60, value % 60)
}

private fun outageDuration(strings: Strings, startMinutes: Int, endMinutes: Int): String? =
    (endMinutes - startMinutes).takeIf { it > 0 }?.let { formatCountdown(strings, it) }
