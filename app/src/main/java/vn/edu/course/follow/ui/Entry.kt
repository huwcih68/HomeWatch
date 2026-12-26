package vn.edu.course.follow.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import vn.edu.course.follow.BuildConfig
import vn.edu.course.follow.domain.PairCode
import vn.edu.course.follow.domain.Pairing
import vn.edu.course.follow.domain.hasCommaInEmailDomain
import vn.edu.course.follow.presentation.FamilyState
import vn.edu.course.follow.presentation.FamilyViewModel

@Composable
fun Entry(state: FamilyState, model: FamilyViewModel) {
    val anonymous = state.account?.child == true
    var child by rememberSaveable(anonymous) { mutableStateOf(anonymous) }
    var register by rememberSaveable { mutableStateOf(false) }
    fun exitChild() {
        if (anonymous) model.signOut()
        child = false
        model.message(null)
    }
    BackHandler((child || register) && !state.busy) {
        if (child) exitChild() else {
            register = false
            model.message(null)
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Brand()
            Text(when { child -> "Liên kết điện thoại"; register -> "Tạo tài khoản"; else -> "Đăng nhập" },
                style = MaterialTheme.typography.headlineLarge)
            Text(if (child) "Dùng mã trên điện thoại của phụ huynh." else "Dành cho phụ huynh",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (child) ChildForm(state.busy, model) else ParentForm(register, state.busy, model)
            if (state.account == null) state.error?.let { error ->
                Text(error, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!child) {
                TextButton(onClick = { register = !register; model.message(null) },
                    modifier = Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy) {
                    Text(if (register) "Đã có tài khoản? Đăng nhập" else "Chưa có tài khoản? Đăng ký")
                }
            }
            HorizontalDivider()
            OutlinedButton(onClick = {
                if (child) exitChild() else { register = false; child = true; model.message(null) }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !state.busy) {
                Icon(if (child) Icons.Default.Person else Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(if (child) "Về đăng nhập phụ huynh" else "Đây là điện thoại của con")
            }
            if (!BuildConfig.FIREBASE_CONFIGURED) Notice("Chưa cấu hình Firebase. Cần thêm google-services.json và build lại để kết nối.")
            if (BuildConfig.HOMEWATCH_API_URL.isBlank()) {
                Notice("Chưa có địa chỉ máy chủ. Đặt HOMEWATCH_API_URL=https://api.example.org trong local.properties bằng tên miền của bạn rồi build lại.")
            }
        }
    }
}

@Composable
private fun Brand() {
    val color = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(18.dp), color = color.primary, modifier = Modifier.size(50.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.LocationOn, null, tint = color.onPrimary, modifier = Modifier.size(34.dp))
                Icon(Icons.Default.Favorite, null, tint = color.primary, modifier = Modifier.offset(y = (-3).dp).size(14.dp))
            }
        }
        Text("Follow", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineMedium, color = color.primary)
        Spacer(Modifier.weight(1f))
        Canvas(Modifier.width(96.dp).height(56.dp)) {
            val w = size.width
            val h = size.height
            val route = Path().apply {
                moveTo(w*.1f,h*.7f)
                cubicTo(w*.28f,-h*.3f,w*.52f,h*1.32f,w*.83f,h*.32f)
            }
            drawPath(route, color.primary, style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 2.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
            drawCircle(color.primaryContainer, 9.dp.toPx(), Offset(w*.1f,h*.7f))
            drawCircle(color.primary, 4.dp.toPx(), Offset(w*.1f,h*.7f))
            drawCircle(color.tertiaryContainer, 13.dp.toPx(), Offset(w*.83f,h*.32f))
            drawCircle(color.tertiary, 6.dp.toPx(), Offset(w*.83f,h*.32f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParentForm(register: Boolean, busy: Boolean, model: FamilyViewModel) {
    val focus = LocalFocusManager.current
    var email by rememberSaveable { mutableStateOf("") }
    val commaInDomain = hasCommaInEmailDomain(email)
    val password = remember(register) { TextFieldState() }
    var visible by remember(register) { mutableStateOf(false) }
    OutlinedTextField(email, {
        email = it.take(254)
        model.message(null)
    }, Modifier.fillMaxWidth(), label = { Text("Email") },
        isError = commaInDomain,
        supportingText = if (commaInDomain) {
            { Text("Sau dấu @, hãy dùng dấu chấm (.) thay cho dấu phẩy (,).") }
        } else null,
        leadingIcon = { Icon(Icons.Default.Email, null) }, singleLine = true, shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false,
            imeAction = ImeAction.Next))
    OutlinedSecureTextField(state = password, modifier = Modifier.fillMaxWidth(), label = { Text("Mật khẩu") },
        leadingIcon = { Icon(Icons.Default.Lock, null) },
        trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Ẩn" else "Hiện") } },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Button(onClick = {
        focus.clearFocus()
        if (register && password.text.length < 8) model.message("Dùng mật khẩu có ít nhất 8 ký tự.")
        else model.authenticate(email, password.text.toString(), register)
    }, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 54.dp),
        enabled = !busy && !commaInDomain && email.isNotBlank() && password.text.isNotEmpty()) {
        Text(if (register) "Đăng ký" else "Đăng nhập", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ChildForm(busy: Boolean, model: FamilyViewModel) {
    val context = LocalContext.current
    var code by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(name, { name = it.take(64) }, Modifier.fillMaxWidth(), label = { Text("Tên điện thoại") },
        singleLine = true, shape = MaterialTheme.shapes.large)
    OutlinedTextField(code, { code = Pairing.normalize(it).take(10) }, Modifier.fillMaxWidth(),
        label = { Text("Mã ghép nối") }, singleLine = true, shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii))
    FilledTonalButton(onClick = {
        GmsBarcodeScanning.getClient(context).startScan().addOnSuccessListener { barcode ->
            val value = Pairing.normalize(barcode.rawValue.orEmpty())
            if (Pairing.valid(value)) code = value else model.message("QR không chứa mã ghép nối hợp lệ.")
        }.addOnFailureListener { model.message("Không mở được trình quét của Google. Hãy nhập mã bằng tay.") }
    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text("Quét mã QR") }
    Text("Chỉ dùng mã của phụ huynh mà bạn tin tưởng. Bạn quyết định khi nào chia sẻ vị trí và màn hình.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { model.pair(code, name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        enabled = !busy && Pairing.valid(code) && name.isNotBlank()) { Text("Xác nhận liên kết") }
}

@Composable
fun PairDialog(pair: PairCode, close: () -> Unit, regenerate: () -> Unit) {
    var now by remember(pair) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pair) {
        while (now < pair.expiresAt) { delay(1000); now = System.currentTimeMillis() }
    }
    val bitmap by produceState<ImageBitmap?>(null, pair) {
        value = withContext(Dispatchers.Default) {
            val matrix = QRCodeWriter().encode(pair.value, BarcodeFormat.QR_CODE, 600, 600)
            val pixels = IntArray(600*600) { if (matrix[it%600, it/600]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            Bitmap.createBitmap(pixels, 600, 600, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    val seconds = ((pair.expiresAt - now) / 1000).coerceAtLeast(0)
    AlertDialog(onDismissRequest = close, title = { Text("Liên kết thiết bị") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (seconds > 0) {
                Text("Trên điện thoại của con, quét QR hoặc nhập mã dùng một lần.")
                bitmap?.let { Image(it, "Mã QR ghép nối", Modifier.sizeIn(maxWidth = 232.dp, maxHeight = 232.dp).aspectRatio(1f)) }
                Text(pair.value, style = MaterialTheme.typography.titleLarge, letterSpacing = 2.sp)
                Text("Còn %d phút %02d giây".format(seconds/60, seconds%60))
            } else Text("Mã đã hết hạn.")
        }
    }, confirmButton = { TextButton(close) { Text("Đóng") } },
        dismissButton = { TextButton(regenerate) { Text("Tạo mã mới") } })
}

@Composable
fun Notice(text: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
        Text(text, Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
