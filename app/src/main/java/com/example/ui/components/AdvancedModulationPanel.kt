// File: AdvancedModulationPanel.kt
// Purpose: Reusable continuous voice modulation slider rack (pitch semitones, speed,
// emotion intensity, valence, arousal, formant depth, vibrato, breathiness, warmth, air & swing)
// going far beyond discrete emotion presets.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.ModulationArchetype
import com.example.domain.model.VoiceModulationProfile
import java.util.Locale

// Full continuous modulation card used in Dub Console, Player Lab Mixer, and Main Settings.
@Composable
fun AdvancedModulationPanel(
    profile: VoiceModulationProfile,
    onUpdateProfile: (VoiceModulationProfile) -> Unit,
    title: String = "Advanced Voice Modulation (Continuous)",
    subtitle: String = "Fine-tune pitch, speed, mood & timbre continuously beyond fixed 54 presets",
    initiallyExpanded: Boolean = true,
    isBusy: Boolean = false,
    applyButtonLabel: String? = null,
    onApplyAndRender: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var showFineTexture by rememberSaveable { mutableStateOf(true) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = StudioIcons.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onUpdateProfile(VoiceModulationProfile()) },
                        modifier = Modifier.testTag("mod_reset_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.RestartAlt,
                            contentDescription = "Reset voice modulation",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("mod_expand_toggle")
                    ) {
                        Icon(
                            imageVector = if (expanded) StudioIcons.ExpandLess else StudioIcons.ExpandMore,
                            contentDescription = if (expanded) "Collapse modulation sliders" else "Expand modulation sliders"
                        )
                    }
                }
            }

            // One-tap Modulation Archetypes row
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                ModulationArchetype.entries.forEach { archetype ->
                    val matches = profile == archetype.profile
                    FilterChip(
                        selected = matches,
                        onClick = { onUpdateProfile(archetype.profile) },
                        label = { Text(archetype.displayName, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("mod_archetype_${archetype.name}")
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Core Pitch / Speed / Emotion Intensity sliders
                    ContinuousModSlider(
                        label = "Pitch Shift (Semitones)",
                        valueBadge = String.format(
                            Locale.US,
                            "%+.1f st (%.2fx)",
                            profile.pitchSemitones,
                            profile.pitchRatio
                        ),
                        value = profile.pitchSemitones,
                        range = -12f..12f,
                        liveHint = when {
                            profile.pitchSemitones <= -2f -> "Lower, heavier voice"
                            profile.pitchSemitones >= 2f -> "Higher, brighter voice"
                            else -> "Natural speaker pitch"
                        },
                        guide = ControlGuideInfo(
                            title = "Pitch Shift (Semitones)",
                            summary = "Raises or lowers how deep or sharp the voice sounds without changing speaking speed.",
                            lowLabel = "Deeper / heavier (good for villain or trailer voice)",
                            highLabel = "Higher / lighter (good for younger or excited voice)",
                            proTip = "Small changes (-2 to +2 st) keep the voice realistic."
                        ),
                        testTag = "mod_slider_pitch",
                        onValueChange = { onUpdateProfile(profile.copy(pitchSemitones = it)) }
                    )

                    ContinuousModSlider(
                        label = "Speaking Speed",
                        valueBadge = String.format(Locale.US, "%.2fx", profile.speedMultiplier),
                        value = profile.speedMultiplier,
                        range = 0.60f..1.60f,
                        liveHint = when {
                            profile.speedMultiplier < 0.90f -> "Slower & more dramatic"
                            profile.speedMultiplier > 1.12f -> "Faster to fit short lip slots"
                            else -> "Natural conversation speed"
                        },
                        guide = ControlGuideInfo(
                            title = "Speaking Speed",
                            summary = "Controls how fast or slow the dubbed words are spoken.",
                            lowLabel = "Slow, dramatic, emotional delivery",
                            highLabel = "Fast delivery to catch up with rapid lips",
                            proTip = "Use 1.05x–1.18x when Telugu/Hindi words are longer than English."
                        ),
                        testTag = "mod_slider_speed",
                        onValueChange = { onUpdateProfile(profile.copy(speedMultiplier = it)) }
                    )

                    ContinuousModSlider(
                        label = "Emotion Intensity",
                        valueBadge = "${(profile.emotionIntensity * 100).toInt()}%",
                        value = profile.emotionIntensity,
                        range = 0f..2f,
                        liveHint = when {
                            profile.emotionIntensity < 0.7f -> "Subtle, calm emotion"
                            profile.emotionIntensity > 1.3f -> "Strong, dramatic acting"
                            else -> "Balanced acting strength"
                        },
                        guide = ControlGuideInfo(
                            title = "Emotion Intensity",
                            summary = "Scales how strongly the selected mood/emotion affects voice rises, drops, and loudness.",
                            lowLabel = "Soft & natural narration",
                            highLabel = "Bold, theatrical acting",
                            proTip = "Keep around 80%–120% for dialogue; raise to 150%+ for action scenes."
                        ),
                        testTag = "mod_slider_intensity",
                        onValueChange = { onUpdateProfile(profile.copy(emotionIntensity = it)) }
                    )

                    // Continuous 2D Emotion Space: Valence & Arousal
                    ContinuousModSlider(
                        label = "Mood Tone (Dark ↔ Bright)",
                        valueBadge = when {
                            profile.valence < -0.2f -> "Dark ${(profile.valence * 100).toInt()}%"
                            profile.valence > 0.2f -> "Bright +${(profile.valence * 100).toInt()}%"
                            else -> "Neutral"
                        },
                        value = profile.valence,
                        range = -1f..1f,
                        liveHint = when {
                            profile.valence < -0.2f -> "Serious, sad, or tense tone"
                            profile.valence > 0.2f -> "Happy, warm, or hopeful tone"
                            else -> "Neutral emotional coloring"
                        },
                        guide = ControlGuideInfo(
                            title = "Mood Tone (Dark ↔ Bright)",
                            summary = "Shifts the emotional feeling between somber/serious and cheerful/uplifting.",
                            lowLabel = "Darker: grief, suspense, anger",
                            highLabel = "Brighter: joy, warmth, excitement",
                            proTip = "Pair Dark with low Pitch for intense drama scenes."
                        ),
                        testTag = "mod_slider_valence",
                        onValueChange = { onUpdateProfile(profile.copy(valence = it)) }
                    )

                    ContinuousModSlider(
                        label = "Vocal Energy / Arousal",
                        valueBadge = "${(profile.arousal * 100).toInt()}%",
                        value = profile.arousal,
                        range = 0f..1f,
                        liveHint = when {
                            profile.arousal < 0.35f -> "Relaxed & quiet energy"
                            profile.arousal > 0.72f -> "High energy & punchy"
                            else -> "Normal speaking energy"
                        },
                        guide = ControlGuideInfo(
                            title = "Vocal Energy / Arousal",
                            summary = "Controls how calm or pumped-up the speaker sounds.",
                            lowLabel = "Calm, sleepy, whispery",
                            highLabel = "Urgent, heroic, shouting",
                            proTip = "Lower energy works great for voiceovers and calm storytelling."
                        ),
                        testTag = "mod_slider_arousal",
                        onValueChange = { onUpdateProfile(profile.copy(arousal = it)) }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Timbre, Formant & Texture",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Surface(
                            onClick = { showFineTexture = !showFineTexture },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("mod_toggle_texture")
                        ) {
                            Text(
                                text = if (showFineTexture) "Hide" else "Show 6 Sliders",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = showFineTexture) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ContinuousModSlider(
                                label = "Formant / Throat Thickness",
                                valueBadge = when {
                                    profile.formantDepth > 0.12f -> "Deep +${(profile.formantDepth * 100).toInt()}%"
                                    profile.formantDepth < -0.12f -> "Light ${(profile.formantDepth * 100).toInt()}%"
                                    else -> "Natural"
                                },
                                value = profile.formantDepth,
                                range = -1f..1f,
                                liveHint = when {
                                    profile.formantDepth > 0.12f -> "Thicker chest / throat resonance"
                                    profile.formantDepth < -0.12f -> "Lighter, younger voice character"
                                    else -> "Original throat size"
                                },
                                guide = ControlGuideInfo(
                                    title = "Formant / Throat Thickness",
                                    summary = "Changes the physical size/thickness of the speaker's voice without changing musical pitch.",
                                    lowLabel = "Lighter, thinner, youthful voice",
                                    highLabel = "Thicker, heavier, mature voice",
                                    proTip = "Use this with small Pitch changes to make two characters sound distinct."
                                ),
                                testTag = "mod_slider_formant",
                                onValueChange = { onUpdateProfile(profile.copy(formantDepth = it)) }
                            )

                            ContinuousModSlider(
                                label = "Vibrato / Fear Tremor",
                                valueBadge = "${(profile.vibratoDepth * 100).toInt()}%",
                                value = profile.vibratoDepth,
                                range = 0f..1f,
                                liveHint = if (profile.vibratoDepth < 0.12f) "Steady voice" else "Adds trembling emotional waver",
                                guide = ControlGuideInfo(
                                    title = "Vibrato / Fear Tremor",
                                    summary = "Adds subtle rapid pitch wobble so a voice sounds shaky, nervous, crying, or scared.",
                                    lowLabel = "Completely steady & confident",
                                    highLabel = "Shaky / trembling emotional delivery",
                                    proTip = "Keep at 0% for normal talk; try 20%–40% for fear or weeping lines."
                                ),
                                testTag = "mod_slider_vibrato",
                                onValueChange = { onUpdateProfile(profile.copy(vibratoDepth = it)) }
                            )

                            ContinuousModSlider(
                                label = "Breathiness / Whisper Air",
                                valueBadge = "${(profile.breathiness * 100).toInt()}%",
                                value = profile.breathiness,
                                range = 0f..1f,
                                liveHint = if (profile.breathiness < 0.15f) "Crisp clear voice" else "Soft airy whisper texture",
                                guide = ControlGuideInfo(
                                    title = "Breathiness / Whisper Air",
                                    summary = "Blends soft air texture into the voice for close-mic, romantic, or whispered lines.",
                                    lowLabel = "Solid, clear studio projection",
                                    highLabel = "Intimate, soft, breathy whisper",
                                    proTip = "Great for secret-sharing or emotional close-up scenes."
                                ),
                                testTag = "mod_slider_breath",
                                onValueChange = { onUpdateProfile(profile.copy(breathiness = it)) }
                            )

                            ContinuousModSlider(
                                label = "Chest Warmth (Low-Shelf)",
                                valueBadge = "${(profile.warmth * 100).toInt()}%",
                                value = profile.warmth,
                                range = 0f..1f,
                                liveHint = if (profile.warmth > 0.55f) "Rich, warm cinema low-end" else "Lighter bass weight",
                                guide = ControlGuideInfo(
                                    title = "Chest Warmth (Low-Shelf)",
                                    summary = "Boosts warm low frequencies so the dubbed voice sounds fuller and less thin/tinny.",
                                    lowLabel = "Cleaner, lighter low-end",
                                    highLabel = "Full, warm radio/cinema voice",
                                    proTip = "Raising to 40%–65% helps TTS voices feel much more human."
                                ),
                                testTag = "mod_slider_warmth",
                                onValueChange = { onUpdateProfile(profile.copy(warmth = it)) }
                            )

                            ContinuousModSlider(
                                label = "Air Clarity (High-Shelf)",
                                valueBadge = "${(profile.airPresence * 100).toInt()}%",
                                value = profile.airPresence,
                                range = 0f..1f,
                                liveHint = if (profile.airPresence > 0.55f) "Crisp consonants over BGM" else "Softer high frequencies",
                                guide = ControlGuideInfo(
                                    title = "Air Clarity (High-Shelf)",
                                    summary = "Boosts top-end brightness so words cut cleanly through loud background music.",
                                    lowLabel = "Mellow, softer tone",
                                    highLabel = "Bright, crisp studio clarity",
                                    proTip = "Use 35%–60% when background music is loud."
                                ),
                                testTag = "mod_slider_air",
                                onValueChange = { onUpdateProfile(profile.copy(airPresence = it)) }
                            )

                            ContinuousModSlider(
                                label = "Expression Swing (Dynamics)",
                                valueBadge = "${(profile.expressionSwing * 100).toInt()}%",
                                value = profile.expressionSwing,
                                range = 0f..1.5f,
                                liveHint = when {
                                    profile.expressionSwing < 0.7f -> "Flat, even delivery"
                                    profile.expressionSwing > 1.15f -> "Very expressive highs & lows"
                                    else -> "Natural speech variation"
                                },
                                guide = ControlGuideInfo(
                                    title = "Expression Swing (Dynamics)",
                                    summary = "Widens or flattens how much the voice rises and falls across a sentence.",
                                    lowLabel = "Flatter, calm newsreader tone",
                                    highLabel = "Expressive, dramatic highs & lows",
                                    proTip = "Raise slightly to stop long dubbed lines from sounding robotic."
                                ),
                                testTag = "mod_slider_swing",
                                onValueChange = { onUpdateProfile(profile.copy(expressionSwing = it)) }
                            )
                        }
                    }

                    if (onApplyAndRender != null && !applyButtonLabel.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(
                            onClick = onApplyAndRender,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("mod_apply_render_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(applyButtonLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinuousModSlider(
    label: String,
    valueBadge: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    testTag: String,
    liveHint: String? = null,
    guide: ControlGuideInfo? = null,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (guide != null) {
                    InteractiveControlHelpButton(
                        guide = guide,
                        testTag = "${testTag}_help"
                    )
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = valueBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
        if (!liveHint.isNullOrBlank()) {
            Text(
                text = liveHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.testTag(testTag)
        )
    }
}
