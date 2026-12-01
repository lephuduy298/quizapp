package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.LegacyDataMigrator
import com.example.data.local.LegacyImportPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun LegacyDataImportScreen(importer: LegacyDataMigrator, onBack: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<LegacyImportPreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Nhập dữ liệu từ tài khoản cũ", style = MaterialTheme.typography.headlineSmall)
        Text("Đề và thư mục cũ từng được dùng chung trên thiết bị. Việc nhập tạo bản sao riêng cho tài khoản hiện tại; chỉ tiến độ và ghi chú của tài khoản cũ đã xác nhận được chuyển. Lịch sử thi cũ chưa xác định được chủ sẽ được giữ riêng, không cộng vào thống kê.")
        if (preview == null) {
            OutlinedTextField(username, { username = it }, label = { Text("Tên tài khoản cũ trên máy") }, enabled = !busy, singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("Mật khẩu cũ") }, visualTransformation = PasswordVisualTransformation(), enabled = !busy, singleLine = true)
            Button(enabled = !busy, onClick = {
                busy = true; message = null
                scope.launch {
                    try { preview = importer.preview(username, password); password = "" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.message ?: "Không thể kiểm tra dữ liệu cũ." }
                    finally { busy = false }
                }
            }) { Text("Xem trước") }
        } else {
            Text("Sẽ nhập toàn bộ ${preview!!.quizCount} đề dùng chung, ${preview!!.questionCount} câu hỏi và ${preview!!.progressCount} bản ghi ôn tập của tài khoản cũ. Các cài đặt và ghi chú hiện có của bạn được giữ nguyên.")
            Button(enabled = !busy, onClick = {
                busy = true; message = null
                scope.launch {
                    try { importer.confirmImport(preview!!.id); message = "Đã nhập dữ liệu. Nguồn cũ vẫn được giữ."; preview = null }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.message ?: "Chưa thể hoàn tất. Hãy đăng nhập lại để phục hồi." }
                    finally { busy = false }
                }
            }) { Text("Xác nhận nhập") }
        }
        message?.let { Text(it) }
        TextButton(enabled = !busy, onClick = onBack) { Text("Quay lại") }
    }
}
