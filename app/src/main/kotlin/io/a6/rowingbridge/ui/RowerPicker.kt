package io.a6.rowingbridge.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.R
import io.a6.rowingbridge.rower.FoundRower
import kotlinx.coroutines.flow.Flow
import java.io.IOException

/** Lists rowers as they show up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RowerPicker(
    nearbyRowers: () -> Flow<List<FoundRower>>,
    onPick: (FoundRower) -> Unit,
    onDismiss: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    var rowers by remember { mutableStateOf(emptyList<FoundRower>()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            nearbyRowers().collect { rowers = it }
        } catch (e: IOException) {
            error = e.message
        }
    }

    Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text("Choose your rower", style = MaterialTheme.typography.titleLarge)
            Text(
                error ?: "Pull the handle once to wake it up. It is remembered for next time.",
                Modifier.padding(vertical = 8.dp),
                color = if (error == null) palette.muted else palette.alert,
            )
            if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
        for (rower in rowers) {
            ListItem(
                headlineContent = { Text(rower.name) },
                supportingContent = { Text(rower.kind) },
                leadingContent = { Icon(painterResource(R.drawable.ic_bluetooth), null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { onPick(rower) }.padding(horizontal = 8.dp),
            )
        }
    }
}
