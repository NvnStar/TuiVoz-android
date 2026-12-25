package vn.tuivoz.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import vn.tuivoz.app.R
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.ApiOrigin

internal const val INVALID_ENDPOINT = "Nhập địa chỉ HTTPS của máy chủ, không kèm đường dẫn, ví dụ https://maychu.example."

@Composable
internal fun EndpointSetupScreen(app: TuiVozApplication, state: TuiVozApplication.EndpointState) {
    val selection = state.selection ?: return
    var editedAddress by rememberSaveable { mutableStateOf<String?>(null) }
    val input = editedAddress ?: selection.origin.value
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val busy = state.checking || state.committing
    BackHandler(enabled = busy) { app.cancelEndpointCheck() }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            val height = maxHeight
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = height).padding(24.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Image(painterResource(R.drawable.ic_tuivoz), contentDescription = null,
                            modifier = Modifier.size(48.dp))
                        Text("Chọn máy chủ TuiVoz", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    }
                    Text("Kết nối TuiVoz tới cộng đồng VOZ hoặc máy chủ riêng bạn tin tưởng. Kiểm tra địa chỉ HTTPS rồi tiếp tục.")
                    EndpointAddressField(input, enabled = !busy, invalid = error == INVALID_ENDPOINT) {
                        editedAddress = it
                        error = null
                        app.clearEndpointError()
                    }
                    if (!app.defaultOrigin.isHttps) GuestEndpointNotice(app.defaultOrigin)
                    EndpointFeedback(state, error, app::cancelEndpointCheck)
                    Text("Máy chủ và nhà cung cấp dịch vụ lưu trữ có thể thấy địa chỉ IP của bạn. Chỉ dùng máy chủ bạn tin tưởng; máy chủ xử lý yêu cầu đăng nhập, tin nhắn và tệp bạn tải lên.")
                    Button(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        onClick = {
                            error = null
                            val candidate = app.candidate(input)
                            if (candidate == null) error = INVALID_ENDPOINT
                            else app.choose(candidate, useDefault = candidate == app.defaultOrigin)
                        }
                    ) { Text("Tiếp tục") }
                    TextButton(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        onClick = { editedAddress = app.defaultOrigin.value; error = null; app.clearEndpointError() }
                    ) { Text("Dùng địa chỉ mặc định") }
                }
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp).heightIn(min = 48.dp),
                    onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/TuiVibe/TuiVoz#deploy".toUri())
                                .addCategory(Intent.CATEGORY_BROWSABLE))
                        } catch (_: ActivityNotFoundException) {
                            error = "Không có trình duyệt để mở GitHub."
                        }
                    }
                ) { Text("Hướng dẫn tự triển khai TuiVoz trên Vercel ↗\nMở GitHub trong trình duyệt") }
            }
        }
    }
}

@Composable
internal fun EndpointAddressField(input: String, enabled: Boolean, invalid: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        input, onChange, Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text("Địa chỉ máy chủ") }, isError = invalid, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
    )
}

@Composable
internal fun GuestEndpointNotice(origin: ApiOrigin) {
    Text("Máy chủ HTTP ${origin.value} chỉ dùng để đọc với tư cách khách.", style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun EndpointFeedback(state: TuiVozApplication.EndpointState, error: String?, onCancel: () -> Unit) {
    if (state.checking || state.committing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(
            if (state.checking) "Đang kiểm tra máy chủ…" else "Đang lưu máy chủ…",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (state.checking) TextButton(onCancel, Modifier.heightIn(min = 48.dp)) { Text("Hủy kiểm tra") }
    }
    (error ?: state.error)?.let {
        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
}
