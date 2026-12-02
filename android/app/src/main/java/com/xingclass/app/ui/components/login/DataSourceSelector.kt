package com.xingclass.app.ui.components.login

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.xingclass.app.R
import com.xingclass.app.domain.model.DataSourceOption
import com.xingclass.app.ui.components.neumorphic.NeumorphicButton
import com.xingclass.app.ui.components.neumorphic.NeumorphicElevation
import com.xingclass.app.ui.components.neumorphic.NeumorphicSurface
import com.xingclass.app.ui.theme.LocalNeumorphicColors
import com.xingclass.app.ui.theme.XingClassType
import com.xingclass.app.ui.theme.XingRadii
import com.xingclass.app.ui.theme.XingSpacing

/**
 * Data-source switcher. Only rendered on the login screen; the schedule/settings screens never
 * show a persistent source switcher.
 */
@Composable
fun DataSourceSelector(
    options: List<DataSourceOption>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNeumorphicColors.current
    var expanded by remember { mutableStateOf(false) }
    val selected = options.firstOrNull { it.id == selectedId } ?: options.firstOrNull()

    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.login_data_source_label),
            style = XingClassType.label,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(XingSpacing.sm))
        NeumorphicButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 13.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = selected?.displayName ?: "",
                    style = XingClassType.bodyStrong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!selected?.subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = selected.subtitle,
                        style = XingClassType.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(XingSpacing.sm))
            Text(
                text = "▾",
                style = XingClassType.caption,
                color = colors.accent,
            )
        }
    }

    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }) {
            NeumorphicSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(XingRadii.large),
                elevation = NeumorphicElevation.LARGE,
                contentPadding = PaddingValues(XingSpacing.xl),
                contentAlignment = Alignment.CenterStart,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.login_data_source_choose),
                        style = XingClassType.title,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(XingSpacing.md))
                    options.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.RadioButton,
                                ) {
                                    expanded = false
                                    onSelect(option.id)
                                }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.displayName,
                                    style = XingClassType.bodyStrong,
                                    color = colors.textPrimary,
                                )
                                if (option.subtitle.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = option.subtitle,
                                        style = XingClassType.caption,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            if (option.id == selectedId) {
                                Text(
                                    text = "✓",
                                    style = XingClassType.bodyStrong,
                                    color = colors.accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
