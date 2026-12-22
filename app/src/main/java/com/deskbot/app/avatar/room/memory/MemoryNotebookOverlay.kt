package com.deskbot.app.avatar.room.memory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskbot.app.avatar.room.MemoryNotebookUiState
import com.deskbot.app.avatar.room.NotebookSection
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.core.config.AvatarPalette

/**
 * Interactive two-page pixel-styled Open Memory Notebook displayed cleanly over Spark's foreground
 * desk in `SPARK_ROOM` mode after Spark walks to Storage, retrieves the book, and returns to sit.
 */
@Composable
fun MemoryNotebookOverlay(
    notebookState: MemoryNotebookUiState,
    palette: AvatarPalette,
    onSelectSection: (NotebookSection) -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onPutAway: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(palette.primaryArgb)
    val coverDark = Color(0xFF1A1410)
    val pageDark = Color(0xFF11151B)
    val pageBorder = Color(0xFF283340)
    val spread = notebookState.currentSpread

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        // Subtle animated status pill while Spark walks to Storage / Picks / Returns / Puts Away
        if (notebookState.sequenceState.isBusyAnimating()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xD907090C))
                    .border(1.dp, accent, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "NOTEBOOK: ${notebookState.sequenceState.statusLabel.uppercase()}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = accent
                )
            }
        }

        AnimatedVisibility(
            visible = notebookState.sequenceState == NotebookSequenceState.NOTEBOOK_OPEN,
            enter = fadeIn() + scaleIn(initialScale = 0.88f),
            exit = fadeOut() + scaleOut(targetScale = 0.88f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(coverDark)
                    .border(2.dp, accent, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                // Notebook Header + Section Tabs + Put Away Button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Book,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Column {
                            Text(
                                text = "SPARK MEMORY NOTEBOOK",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = accent
                            )
                            if (notebookState.subtitle.isNotBlank()) {
                                Text(
                                    text = notebookState.subtitle,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    ),
                                    color = Color(0xFF9FB0C0)
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NotebookSection.entries.forEach { sec ->
                            val selected = notebookState.activeSection == sec
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) accent else Color(0xFF1F2730))
                                    .border(1.dp, if (selected) accent else pageBorder, RoundedCornerShape(6.dp))
                                    .clickable { onSelectSection(sec) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = sec.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = if (selected) Color.Black else Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF28191D))
                                .border(1.dp, Color(0xFFFF6B6B), RoundedCornerShape(6.dp))
                                .clickable(onClick = onPutAway)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Put Away",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = Color(0xFFFF8F8F)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Put Away",
                                tint = Color(0xFFFF8F8F),
                                modifier = Modifier.height(14.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(5.dp))

                // Two-Page Open Spread with crisp spine divider (sized cleanly over desk tabletop)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                ) {
                    NotebookPageCard(
                        header = spread.leftHeader,
                        lines = spread.leftLines,
                        accent = accent,
                        bg = pageDark,
                        border = pageBorder,
                        highlightWarning = notebookState.isFreshStartBlank,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )

                    // Center Spine
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(accent.copy(alpha = 0.55f))
                    )

                    NotebookPageCard(
                        header = spread.rightHeader,
                        lines = spread.rightLines,
                        accent = accent,
                        bg = pageDark,
                        border = pageBorder,
                        highlightWarning = notebookState.isFreshStartBlank,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Page Footer Navigation
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val canPrev = notebookState.safePageIndex > 0
                    val canNext = notebookState.safePageIndex < notebookState.totalPages - 1
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = canPrev, onClick = onPrevPage)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous page",
                            tint = if (canPrev) accent else Color(0xFF4A5562),
                            modifier = Modifier.height(16.dp)
                        )
                        Text(
                            text = "PREV",
                            softWrap = false,
                            maxLines = 1,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (canPrev) accent else Color(0xFF4A5562)
                        )
                    }

                    Text(
                        text = "PAGE ${notebookState.safePageIndex + 1} / ${notebookState.totalPages}",
                        softWrap = false,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFFB8C4D0)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = canNext, onClick = onNextPage)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "NEXT",
                            softWrap = false,
                            maxLines = 1,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (canNext) accent else Color(0xFF4A5562)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next page",
                            tint = if (canNext) accent else Color(0xFF4A5562),
                            modifier = Modifier.height(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookPageCard(
    header: String,
    lines: List<String>,
    accent: Color,
    bg: Color,
    border: Color,
    highlightWarning: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = if (highlightWarning) Color(0xFFFFB000) else accent
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .height(1.dp)
                .background(border)
        )
        lines.forEach { line ->
            Text(
                text = line.ifEmpty { " " },
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                ),
                color = Color(0xFFEAEFF4),
                modifier = Modifier.padding(vertical = 1.dp)
            )
        }
    }
}
