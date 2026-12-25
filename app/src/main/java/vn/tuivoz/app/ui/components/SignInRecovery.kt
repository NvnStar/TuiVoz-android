package vn.tuivoz.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun SignInFeedback(message: String?, onRecovery: (() -> Unit)?) {
    message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    if (onRecovery != null) TextButton(onClick = onRecovery, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("Đã nhận mã từ VOZ OAuth Helper?")
    }
}

@Composable
internal fun SignInRecovery(
    busy: Boolean,
    expired: Boolean,
    error: String?,
    onSubmit: (String, String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    var codeOnly by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var state by remember { mutableStateOf("") }
    val complete = if (codeOnly) code.isNotBlank() && state.isNotBlank() else link.isNotBlank()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Hoàn tất đăng nhập") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!expired) {
                    if (codeOnly) {
                        RecoveryField(code, { code = it.take(2048) }, "Mã ủy quyền", !busy)
                        RecoveryField(state, { state = it.take(256) }, "Mã đối chiếu (state)", !busy)
                        Text("Sao chép dòng “state:” bên dưới mã trong cùng cửa sổ VOZ OAuth Helper. Mã này giúp xác nhận đúng lần đăng nhập.")
                        Text("Nếu thiếu state, hãy tắt VOZ OAuth Helper rồi đăng nhập lại.")
                    } else {
                        Text("Dán toàn bộ liên kết vozma26://oauth… từ VOZ OAuth Helper.")
                        RecoveryField(link, { link = it.take(4096) }, "Liên kết trả về", !busy)
                    }
                    TextButton(onClick = { codeOnly = !codeOnly }, enabled = !busy) {
                        Text(if (codeOnly) "Tôi có liên kết trả về" else "Tôi chỉ có mã")
                    }
                }
                error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
                if (error != null) TextButton(onClick = onRetry, enabled = !busy) { Text("Đăng nhập lại") }
            }
        },
        confirmButton = {
            if (!expired) TextButton(enabled = complete && !busy, onClick = {
                if (codeOnly) onSubmit(code, state) else onSubmit(link, "")
            }) { Text("Hoàn tất") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Hủy") } }
    )
}

@Composable
private fun RecoveryField(value: String, onValueChange: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(), label = { Text(label) })
}
