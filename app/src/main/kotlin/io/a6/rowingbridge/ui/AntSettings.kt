package io.a6.rowingbridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.ant.AntConfig

private const val KEY_PAGE = "https://developer.garmin.com/ant-program/ant-ant-plus/network-keys/"

/** The network key, and for the curious what the watch gets to see. */
@Composable
fun AntSettings(
    config: AntConfig,
    onSave: (AntConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var key by rememberSaveable { mutableStateOf(config.networkKey.takeIf { it != AntConfig.BUILT_IN_KEY }.orEmpty()) }
    var device by rememberSaveable { mutableStateOf("${config.deviceNumber}") }
    var manufacturer by rememberSaveable { mutableStateOf("${config.manufacturerId}") }
    var product by rememberSaveable { mutableStateOf("${config.productId}") }
    var hardware by rememberSaveable { mutableStateOf("${config.hwRevision}") }
    var software by rememberSaveable { mutableStateOf("${config.swMain}") }
    var supplemental by rememberSaveable { mutableStateOf("${config.swSupplemental}") }

    val networkKey = if (key.isBlank()) AntConfig.BUILT_IN_KEY else AntConfig.parseNetworkKey(key)
    val values =
        listOf(
            device.within(1..0xffff),
            manufacturer.within(0..0xffff),
            product.within(0..0xffff),
            hardware.within(0..0xff),
            software.within(0..0xff),
            supplemental.within(0..0xff),
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ANT+") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    buildAnnotatedString {
                        append("Watches only find devices that use the ANT+ network key. Garmin publishes it on its ")
                        val style = SpanStyle(palette.accent, textDecoration = TextDecoration.Underline)
                        withLink(LinkAnnotation.Url(KEY_PAGE, TextLinkStyles(style))) { append("developer site") }
                        append(" (the 64-bit ANT+ key). It stays on this device.")
                    },
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Network key") },
                    supportingText = {
                        val builtIn = key.isBlank() && config.copy(networkKey = AntConfig.BUILT_IN_KEY).hasNetworkKey
                        Text(
                            when {
                                networkKey == null -> "Needs 16 hex digits"
                                builtIn -> "Built in, leave empty"
                                else -> "16 hex digits"
                            },
                        )
                    },
                    isError = networkKey == null,
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii,
                        ),
                )
                NumberFields("Device number" to device, "Manufacturer" to manufacturer, values.subList(0, 2)) { a, b ->
                    device = a
                    manufacturer = b
                }
                NumberFields("Product" to product, "Hardware rev." to hardware, values.subList(2, 4)) { a, b ->
                    product = a
                    hardware = b
                }
                NumberFields("Software" to software, "Software suppl." to supplemental, values.subList(4, 6)) { a, b ->
                    software = a
                    supplemental = b
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = networkKey != null && null !in values,
                onClick = {
                    val (number, maker, model, hw, sw) = values.map { it!! }
                    onSave(AntConfig(number, maker, model, hw, sw, values.last()!!, networkKey!!))
                    onDismiss()
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun String.within(range: IntRange) = toIntOrNull()?.takeIf { it in range }

@Composable
private fun NumberFields(
    first: Pair<String, String>,
    second: Pair<String, String>,
    values: List<Int?>,
    onChange: (String, String) -> Unit,
) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    OutlinedTextField(
        value = first.second,
        onValueChange = { onChange(it, second.second) },
        modifier = Modifier.weight(1f),
        label = { Text(first.first, maxLines = 1) },
        isError = values[0] == null,
        singleLine = true,
        keyboardOptions = keyboard,
    )
    OutlinedTextField(
        value = second.second,
        onValueChange = { onChange(first.second, it) },
        modifier = Modifier.weight(1f),
        label = { Text(second.first, maxLines = 1) },
        isError = values[1] == null,
        singleLine = true,
        keyboardOptions = keyboard,
    )
}
