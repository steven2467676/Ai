package com.example.autobelajar

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SolverScreen(contentResolver) } }
    }
    override fun onResume() {
        super.onResume()
        // Permission state is refreshed when user returns from Android settings.
    }
}

@Composable
fun SolverScreen(resolver: ContentResolver) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var apiKey by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var bubbleEnabled by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { imageUri = it }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("AutoBelajar AI", style = MaterialTheme.typography.headlineMedium)
        Text("Asisten belajar dengan tombol melayang, analisis foto, pilihan ganda, dan esai.")
        Card {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Floating Assistant", style = MaterialTheme.typography.titleMedium)
                Text("Aktifkan izin tampil di atas aplikasi lain agar tombol AI bisa muncul saat kamu membuka aplikasi lain.")
                Button(onClick = {
                    if (!Settings.canDrawOverlays(context)) {
                        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        context.startActivity(intent)
                    } else {
                        context.startService(Intent(context, FloatingBubbleService::class.java))
                        bubbleEnabled = true
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Aktifkan tombol melayang") }
                OutlinedButton(onClick = {
                    context.stopService(Intent(context, FloatingBubbleService::class.java))
                    bubbleEnabled = false
                }, modifier = Modifier.fillMaxWidth()) { Text("Matikan tombol melayang") }
                Text(if (Settings.canDrawOverlays(context)) "Izin overlay tersedia." else "Izin overlay belum diberikan.", style = MaterialTheme.typography.bodySmall)
            }
        }

        OutlinedTextField(apiKey, { apiKey = it }, label = { Text("OpenAI API key") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Text("Untuk prototipe pribadi. Jangan bagikan API key atau APK yang berisi kunci pribadi.")
        OutlinedTextField(question, { question = it }, label = { Text("Tempel satu atau beberapa soal") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
        OutlinedButton(onClick = { picker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
            Text(if (imageUri == null) "Pilih screenshot / foto soal" else "Ganti screenshot / foto")
        }
        if (imageUri != null) Text("Gambar dipilih.")
        Button(onClick = {
            loading = true; error = ""; answer = ""
            scope.launch {
                try {
                    answer = withContext(Dispatchers.IO) { solveWithOpenAI(apiKey.trim(), question.trim(), imageUri, resolver) }
                } catch (e: Exception) {
                    error = e.message ?: "Terjadi kesalahan."
                } finally { loading = false }
            }
        }, enabled = !loading && apiKey.isNotBlank() && (question.isNotBlank() || imageUri != null), modifier = Modifier.fillMaxWidth()) {
            Text(if (loading) "Sedang menganalisis..." else "SOLVE ALL")
        }
        if (error.isNotBlank()) Text("Error: $error", color = MaterialTheme.colorScheme.error)
        if (answer.isNotBlank()) {
            Divider()
            Text("Hasil dan pembahasan", style = MaterialTheme.typography.titleLarge)
            Text(answer)
            Text("Periksa hasilnya. Kamu yang menentukan jawaban akhir dan mengisi formulir.")
        }
        Text("Batasan: tombol melayang hanya membuka asisten. Aplikasi tidak memantau layar, mengklik jawaban di Google Forms, mengirim formulir, atau melewati sistem deteksi.")
    }
}

private fun solveWithOpenAI(key: String, prompt: String, uri: Uri?, resolver: ContentResolver): String {
    require(key.startsWith("sk-")) { "Masukkan API key OpenAI yang valid." }
    val content = JSONArray()
    val instruction = """
        Kamu adalah tutor belajar. Analisis semua soal yang diberikan.
        Untuk setiap soal, tulis nomor, jawaban yang disarankan, dan penjelasan singkat.
        Untuk pilihan ganda, sebutkan opsi dan alasan. Untuk esai, buat draf jawaban jelas yang menjawab pertanyaan.
        Jika gambar tidak terbaca atau informasi kurang, katakan dengan jujur dan jangan menebak.
        Jawab dalam Bahasa Indonesia.
        ${if (prompt.isNotBlank()) "Soal:\n$prompt" else ""}
    """.trimIndent()
    content.put(JSONObject().put("type", "text").put("text", instruction))
    if (uri != null) {
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Gambar tidak bisa dibaca.")
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Format gambar tidak didukung.")
        val maxSide = 1600
        val ratio = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val scaled = if (ratio < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width*ratio).toInt(), (bitmap.height*ratio).toInt(), true) else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$encoded")))
    }
    val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
    val body = JSONObject().put("model", "gpt-4o-mini").put("messages", messages).put("max_tokens", 3000)
    val request = Request.Builder().url("https://api.openai.com/v1/chat/completions")
        .addHeader("Authorization", "Bearer $key").addHeader("Content-Type", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    OkHttpClient().newCall(request).execute().use { response ->
        val raw = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val msg = try { JSONObject(raw).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
            error(msg?.takeIf { it.isNotBlank() } ?: "Permintaan gagal (${response.code}).")
        }
        return JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
    }
}
