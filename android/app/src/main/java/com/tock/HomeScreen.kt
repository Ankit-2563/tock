package com.tock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class HomeTab(val label: String) {
    THEMES("Themes"),
    TIMER("Timer"),
    ALARM("Alarm"),
    SETTINGS("Settings")
}

@Immutable
data class HomeUiState(
    val selectedTheme: ClockTheme = ClockTheme.NO_DRAMA,
    val use24Hour: Boolean = true,
    val dndEnabled: Boolean = true,
    val hasDndPermission: Boolean = false,
    val burnInProtection: Boolean = true,
    val soundEnabled: Boolean = true,
    val lowPower: Boolean = false
)

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    timerState: TimerState,
    alarmState: AlarmState?,
    onSelectThemeAndLaunch: (ClockTheme) -> Unit,
    onSetTimer: (hours: Int, minutes: Int, seconds: Int) -> Unit,
    onPauseTimer: () -> Unit,
    onResumeTimer: () -> Unit,
    onCancelTimer: () -> Unit,
    onTimerCompleted: () -> Unit,
    onSetAlarm: (hour24: Int, minute: Int, second: Int, repeatDays: Set<Int>) -> Unit,
    onToggleAlarmEnabled: (Boolean) -> Unit,
    onDeleteAlarm: () -> Unit,
    onToggle24Hour: (Boolean) -> Unit,
    onToggleDnd: (Boolean) -> Unit,
    onToggleBurnIn: (Boolean) -> Unit,
    onToggleSound: (Boolean) -> Unit,
    onToggleLowPower: (Boolean) -> Unit,
    onOpenScreenSaverSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var currentTab by remember { mutableStateOf(HomeTab.THEMES) }
    var editorMode by remember { mutableStateOf<SettingMode?>(null) }

    if (editorMode != null) {
        BackHandler {
            editorMode = null
        }
    }

    AnimatedContent(
        targetState = editorMode,
        transitionSpec = {
            fadeIn(tween(220)) togetherWith fadeOut(tween(180))
        },
        label = "homeOrEditor",
        modifier = modifier.fillMaxSize()
    ) { activeEditorMode ->
        if (activeEditorMode != null) {
            val nowMs = remember(activeEditorMode, timerState) { System.currentTimeMillis() }
            val initialTimerHms = remember(timerState, nowMs) {
                if (timerState.isConfigured && timerState.computeRemainingMs(nowMs) > 0L) {
                    timerState.toHms(nowMs)
                } else {
                    Triple(0, 10, 30)
                }
            }
            val initialAlarmHms = remember(alarmState) {
                if (alarmState != null) {
                    Triple(alarmState.hour24, alarmState.minute, alarmState.second)
                } else {
                    Triple(7, 0, 0)
                }
            }

            TimerAlarmSettingScreen(
                initialMode = activeEditorMode,
                initialTimerHms = initialTimerHms,
                initialAlarmHms = initialAlarmHms,
                initialRepeatDays = alarmState?.repeatDays ?: emptySet(),
                onConfirmTimer = { h, m, s ->
                    onSetTimer(h, m, s)
                    editorMode = null
                    currentTab = HomeTab.TIMER
                },
                onConfirmAlarm = { h, m, s, repeatDays ->
                    onSetAlarm(h, m, s, repeatDays)
                    editorMode = null
                    currentTab = HomeTab.ALARM
                },
                onBack = { editorMode = null }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TockColors.LightSurface)
                    .statusBarsPadding()
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                    },
                    label = "homeTabBody",
                    modifier = Modifier.fillMaxSize()
                ) { tab ->
                    when (tab) {
                        HomeTab.THEMES -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp)
                                    .padding(top = 24.dp, bottom = 104.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = TockColors.DarkText,
                                    modifier = Modifier.padding(bottom = 20.dp)
                                )
                                ThemesTabContent(
                                    selectedTheme = uiState.selectedTheme,
                                    use24Hour = uiState.use24Hour,
                                    onSelectThemeAndLaunch = onSelectThemeAndLaunch
                                )
                            }
                        }
                        HomeTab.TIMER -> {
                            ActiveTimerScreen(
                                timerState = timerState,
                                use24Hour = uiState.use24Hour,
                                alarmState = alarmState,
                                onPause = onPauseTimer,
                                onResume = onResumeTimer,
                                onCancel = onCancelTimer,
                                onOpenEditor = { editorMode = SettingMode.TIMER },
                                onTimerCompleted = onTimerCompleted,
                                modifier = Modifier.padding(bottom = 84.dp)
                            )
                        }
                        HomeTab.ALARM -> {
                            ActiveAlarmScreen(
                                alarmState = alarmState,
                                use24Hour = uiState.use24Hour,
                                onToggleEnabled = onToggleAlarmEnabled,
                                onDeleteAlarm = onDeleteAlarm,
                                onOpenEditor = { editorMode = SettingMode.ALARM },
                                modifier = Modifier.padding(bottom = 84.dp)
                            )
                        }
                        HomeTab.SETTINGS -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp)
                                    .padding(top = 24.dp, bottom = 104.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = TockColors.DarkText,
                                    modifier = Modifier.padding(bottom = 20.dp)
                                )
                                SettingsTabContent(
                                    uiState = uiState,
                                    onToggle24Hour = onToggle24Hour,
                                    onToggleDnd = onToggleDnd,
                                    onToggleBurnIn = onToggleBurnIn,
                                    onToggleSound = onToggleSound,
                                    onToggleLowPower = onToggleLowPower,
                                    onOpenScreenSaverSettings = onOpenScreenSaverSettings
                                )
                            }
                        }
                    }
                }

                // Bottom floating pill navigation bar
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HomeTab.entries.forEach { tab ->
                        HomeNavPill(
                            label = tab.label,
                            selected = tab == currentTab,
                            onClick = { currentTab = tab },
                            modifier = Modifier.testTag("home_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeNavPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "pillScale"
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (selected) TockColors.DarkText else TockColors.White,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) TockColors.White else TockColors.DarkText,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun ThemesTabContent(
    selectedTheme: ClockTheme,
    use24Hour: Boolean,
    onSelectThemeAndLaunch: (ClockTheme) -> Unit
) {
    val previewTime = remember(use24Hour) {
        formatClockTime(rawHour24 = 0, minute = 2, use24Hour = use24Hour)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ClockTheme.entries.forEach { theme ->
            val isSelected = theme == selectedTheme
            ThemeCard(
                theme = theme,
                isSelected = isSelected,
                previewTime = previewTime,
                onClick = { onSelectThemeAndLaunch(theme) }
            )
        }
    }
}

@Composable
private fun ThemeCard(
    theme: ClockTheme,
    isSelected: Boolean,
    previewTime: ClockTimeState,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "themeCardScale"
    )

    Surface(
        shape = RoundedCornerShape(28.dp),
        border = if (isSelected) BorderStroke(2.5.dp, TockColors.SystemRed) else null,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(2.1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(28.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .testTag("theme_card_${theme.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            NoDramaClockFace(
                timeState = previewTime,
                animateDigits = false,
                modifier = Modifier.fillMaxSize()
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x991C1C1E)
                ) {
                    Text(
                        text = theme.displayName,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TockColors.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                if (isSelected) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = TockColors.SystemRed
                    ) {
                        Text(
                            text = "ACTIVE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = TockColors.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTabContent(
    uiState: HomeUiState,
    onToggle24Hour: (Boolean) -> Unit,
    onToggleDnd: (Boolean) -> Unit,
    onToggleBurnIn: (Boolean) -> Unit,
    onToggleSound: (Boolean) -> Unit,
    onToggleLowPower: (Boolean) -> Unit,
    onOpenScreenSaverSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = TockColors.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Button(
                onClick = onOpenScreenSaverSettings,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TockColors.DarkText,
                    contentColor = TockColors.White
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Configure Screen Saver (Auto-Start on Charge)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Text(
                text = "Select 'Tock StandBy Clock' → 'When to start: While charging' for native dock mode.",
                fontSize = 12.sp,
                color = TockColors.Gray,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
            )

            HorizontalDivider(color = TockColors.LightGray)

            SettingSwitchRow(
                title = "24-Hour Clock",
                subtitle = "Display 24-hour time or 12-hour with AM/PM",
                checked = uiState.use24Hour,
                onCheckedChange = onToggle24Hour
            )
            HorizontalDivider(color = TockColors.LightGray)

            SettingSwitchRow(
                title = "Do Not Disturb",
                subtitle = if (uiState.hasDndPermission) {
                    "Silence notifications while StandBy clock is active"
                } else {
                    "Requires permission to silence (tap to grant)"
                },
                checked = uiState.dndEnabled,
                onCheckedChange = onToggleDnd
            )
            HorizontalDivider(color = TockColors.LightGray)

            SettingSwitchRow(
                title = "OLED Burn-in Protection",
                subtitle = "Shifts pixels subtly every 60s to protect AMOLED",
                checked = uiState.burnInProtection,
                onCheckedChange = onToggleBurnIn
            )
            HorizontalDivider(color = TockColors.LightGray)

            SettingSwitchRow(
                title = "Acoustic Mechanical Ticks",
                subtitle = "Subtle tick on minutes and deep tick on hours",
                checked = uiState.soundEnabled,
                onCheckedChange = onToggleSound
            )
            HorizontalDivider(color = TockColors.LightGray)

            SettingSwitchRow(
                title = "Low Power Mode",
                subtitle = "Dims display brightness during StandBy",
                checked = uiState.lowPower,
                onCheckedChange = onToggleLowPower
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = TockColors.DarkText
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = TockColors.Gray
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TockColors.White,
                checkedTrackColor = TockColors.DarkText
            )
        )
    }
}
