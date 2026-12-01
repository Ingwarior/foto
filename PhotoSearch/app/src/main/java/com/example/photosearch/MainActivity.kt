package com.example.photosearch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val index = remember { PhotoIndex(ctx) }
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
               else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var photos by remember { mutableStateOf(emptyList<Photo>()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Photo>?>(null) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(granted) {
        if (!granted) { launcher.launch(perm); return@LaunchedEffect }
        photos = index.queryPhotos()
        index.indexNew(photos) { d, t -> status = "Індексація: $d / $t" }
        status = ""
    }

    fun doSearch() = scope.launch {
        if (query.isBlank()) { results = null; status = ""; return@launch }
        status = "Пошук…"
        try {
            val orig = query.trim().lowercase().split(Regex("\\s+")).take(2)
            val found = index.search(index.toEnglish(orig), orig, photos)
            results = found
            status = "Знайдено: ${found.size}"
        } catch (e: Exception) {
            status = "Помилка: ${e.message}"
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(8.dp)) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            label = { Text("Що шукаємо? (1–2 слова)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { doSearch() }),
            modifier = Modifier.fillMaxWidth()
        )
        if (status.isNotEmpty()) Text(status, Modifier.padding(4.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(results ?: photos, key = { it.id }) { p ->
                AsyncImage(
                    model = p.uri, contentDescription = p.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.aspectRatio(1f).clickable {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW).setDataAndType(p.uri, "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }
                )
            }
        }
    }
}
