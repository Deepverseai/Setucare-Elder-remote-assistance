package com.setucare.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.setucare.app.R
import com.setucare.app.signaling.ServerWarmupState
import com.setucare.app.signaling.SignalingPrewarmer
import com.setucare.app.config.AppConfig

@Composable
fun HomeScreen(
    onSelectParentMode: () -> Unit,
    onSelectHelperMode: () -> Unit,
    onOpenGuide: () -> Unit = {},
    prewarmer: SignalingPrewarmer? = SignalingPrewarmer.shared
) {
    val colorScheme = MaterialTheme.colorScheme
    val isSignalingConfigured = AppConfig.isSignalingConfigured
    val warmupState = if (prewarmer != null) {
        prewarmer.state.collectAsStateWithLifecycle().value
    } else {
        ServerWarmupState.IDLE
    }

    LaunchedEffect(isSignalingConfigured, prewarmer) {
        if (isSignalingConfigured && prewarmer != null) {
            prewarmer.warmUp()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colorScheme.primaryContainer.copy(alpha = 0.65f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.85f, size.height * 0.08f),
                        radius = size.width * 0.85f
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.85f, size.height * 0.08f)
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                // Brand Header (pure-white logo card + wordmark + ? guide replay + single-line tagline)
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, colorScheme.outlineVariant),
                                shadowElevation = 3.dp,
                                modifier = Modifier
                                    .size(56.dp)
                                    .testTag("home_brand_logo")
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_brand_logo),
                                    contentDescription = stringResource(R.string.brand_logo_content_description),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(7.dp)
                                )
                            }
                            Text(
                                text = AppConfig.APP_DISPLAY_NAME,
                                style = MaterialTheme.typography.headlineLarge,
                                color = colorScheme.onBackground,
                                maxLines = 1
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = colorScheme.surface,
                            border = BorderStroke(1.dp, colorScheme.outlineVariant)
                        ) {
                            IconButton(
                                onClick = onOpenGuide,
                                modifier = Modifier
                                    .size(42.dp)
                                    .testTag("home_guide_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                    contentDescription = stringResource(R.string.home_guide_content_description),
                                    tint = colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.app_tagline),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            letterSpacing = 0.sp
                        ),
                        color = colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_tagline_text")
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Role Card 1: Parent Mode
                RoleSelectionCard(
                    title = stringResource(R.string.home_parent_title),
                    badgeText = stringResource(R.string.home_parent_badge),
                    subtitle = stringResource(R.string.home_parent_subtitle),
                    icon = Icons.Filled.ScreenShare,
                    accentColor = colorScheme.primary,
                    accentContainerColor = colorScheme.primaryContainer,
                    onAccentContainerColor = colorScheme.onPrimaryContainer,
                    testTag = "home_parent_mode_card",
                    onClick = onSelectParentMode
                )

                // Role Card 2: Helper Mode
                RoleSelectionCard(
                    title = stringResource(R.string.home_helper_title),
                    badgeText = stringResource(R.string.home_helper_badge),
                    subtitle = stringResource(R.string.home_helper_subtitle),
                    icon = Icons.Filled.SupportAgent,
                    accentColor = colorScheme.secondary,
                    accentContainerColor = colorScheme.secondaryContainer,
                    onAccentContainerColor = colorScheme.onSecondaryContainer,
                    testTag = "home_helper_mode_card",
                    onClick = onSelectHelperMode
                )
            }

            // Bottom Signaling Status Indicator / Placeholder Warning
            Column(modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)) {
                if (isSignalingConfigured) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colorScheme.primaryContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("signaling_status_ready_chip")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            if (warmupState == ServerWarmupState.WAKING) {
                                CircularProgressIndicator(
                                    color = colorScheme.primary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = stringResource(
                                    when (warmupState) {
                                        ServerWarmupState.WAKING -> R.string.home_signaling_waking
                                        ServerWarmupState.READY -> R.string.home_signaling_live_ready
                                        else -> R.string.home_signaling_ready
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onPrimaryContainer
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colorScheme.tertiaryContainer,
                        border = BorderStroke(1.dp, colorScheme.tertiary.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("signaling_status_warning_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = colorScheme.tertiary,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(24.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.home_signaling_placeholder_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = stringResource(R.string.home_signaling_placeholder_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleSelectionCard(
    title: String,
    badgeText: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    accentContainerColor: Color,
    onAccentContainerColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.5.dp, colorScheme.outline),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(accentContainerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accentContainerColor
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = onAccentContainerColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colorScheme.onSurfaceVariant
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(accentColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.titleSmall,
                    color = accentColor
                )
            }
        }
    }
}
