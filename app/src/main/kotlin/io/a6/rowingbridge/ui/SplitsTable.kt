package io.a6.rowingbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.session.Split
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatDelta
import io.a6.rowingbridge.session.formatDuration
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatPace

@Composable
fun SplitsTable(result: SessionResult) =
    Column {
        TableRow {
            HeaderCell("500 m", 1.3f, TextAlign.Start)
            HeaderCell("Pace")
            HeaderCell("vs avg")
            HeaderCell("SPM", 0.8f)
            HeaderCell("Watt", 0.8f)
        }
        for (split in result.splits) {
            HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
            SplitRow(split, result)
        }
        HorizontalDivider(color = palette.line)
        TableRow {
            Cell("Session", 1.3f, palette.muted, TextAlign.Start)
            Cell(formatPace(result.avgPaceSec), color = palette.pace)
            Cell(formatDuration(result.timeSec))
            Cell(formatDecimal(result.avgSpm), 0.8f, palette.rate)
            Cell(formatInt(result.avgWatts), 0.8f, palette.power)
        }
    }

@Composable
private fun SplitRow(
    split: Split,
    result: SessionResult,
) {
    val delta = split.paceSec - result.avgPaceSec
    val mark =
        when (split.index) {
            result.fastestSplit?.index -> palette.accent
            result.slowestSplit?.index -> palette.alert
            else -> null
        }
    TableRow(
        Modifier
            .background(mark?.copy(alpha = 0.12f) ?: Color.Transparent)
            .alpha(if (split.partial) 0.7f else 1f),
    ) {
        Cell("${split.fromM}–${split.toM.toInt()}", 1.3f, align = TextAlign.Start)
        Cell(formatPace(split.paceSec), color = palette.pace)
        Cell(formatDelta(delta), color = if (delta <= 0) palette.accent else palette.alert)
        Cell(formatDecimal(split.spm), 0.8f, palette.rate)
        Cell(formatInt(split.watts), 0.8f, palette.power)
    }
}

/** Newest splits first, for the live screen. */
@Composable
fun CompactSplits(splits: List<Split>) =
    Column {
        if (splits.isEmpty()) Caption("After 500 m")
        for (split in splits.asReversed()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Cell("${split.index}", 0.5f, palette.muted, TextAlign.Start)
                Cell(formatPace(split.paceSec), color = palette.pace)
                Cell(formatInt(split.watts), 0.7f, palette.power)
            }
        }
    }

@Composable
internal fun TableRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) = Row(
    modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

@Composable
internal fun RowScope.HeaderCell(
    text: String,
    weight: Float = 1f,
    align: TextAlign = TextAlign.End,
) = Text(text, Modifier.weight(weight), color = palette.muted, fontSize = 12.sp, textAlign = align, maxLines = 1)

@Composable
internal fun RowScope.Cell(
    text: String,
    weight: Float = 1f,
    color: Color = palette.ink,
    align: TextAlign = TextAlign.End,
) = Text(
    text,
    Modifier.weight(weight),
    color = color,
    style = NumberStyle,
    fontSize = 17.sp,
    textAlign = align,
    maxLines = 1,
)
