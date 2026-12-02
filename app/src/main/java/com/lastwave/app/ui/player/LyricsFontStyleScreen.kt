package com.lastwave.app.ui.player

import android.graphics.Typeface
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.data.local.ImportedLyricsFont
import com.lastwave.app.ui.settings.SettingsViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LyricsFontStyleScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val misc by viewModel.misc.collectAsStateWithLifecycle()
    val activeFontPath = misc.importedLyricsFonts
        .firstOrNull { it.id == misc.selectedLyricsCustomFontId }?.filePath
    val previewFamily = rememberLyricsFontFamily(misc.lyricsFont, activeFontPath)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
                    )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                        .orEmpty().ifBlank { "Imported lyrics font.ttf" }
                    val extension = name.substringAfterLast('.', "").lowercase()
                    require(extension in setOf("ttf", "otf", "ttc")) {
                        "Choose a .ttf, .otf or .ttc font file"
                    }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to read the selected font")
                    require(bytes.isNotEmpty() && bytes.size <= 20 * 1024 * 1024) {
                        "Font file must be between 1 byte and 20 MB"
                    }
                    val directory = File(context.filesDir, "lyrics_fonts").apply { mkdirs() }
                    val destination = File(directory, "${UUID.randomUUID()}.$extension")
                    destination.writeBytes(bytes)
                    try {
                        Typeface.createFromFile(destination)
                    } catch (error: Throwable) {
                        destination.delete()
                        throw IllegalArgumentException("This font file could not be loaded", error)
                    }
                    ImportedLyricsFont(
                        id = UUID.randomUUID().toString(),
                        name = name.substringBeforeLast('.').ifBlank { name },
                        filePath = destination.absolutePath,
                    )
                }
            }
            result.onSuccess { font ->
                viewModel.setImportedLyricsFonts(misc.importedLyricsFonts + font)
                viewModel.setLyricsFontSelection(LyricsFont.CUSTOM, font.id)
                Toast.makeText(context, "${font.name} added", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Toast.makeText(context, error.message ?: "Unable to import this font", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text("Lyrics font style", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Choose a typeface for every lyrics view",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 18.dp, end = 18.dp, top = 8.dp, bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live preview", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(
                            "The words should feel like music.",
                            fontFamily = previewFamily,
                            fontSize = 27.sp,
                            lineHeight = 36.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "हर धुन में एक कहानी है",
                            fontFamily = previewFamily,
                            fontSize = 23.sp,
                            lineHeight = 32.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (misc.lyricsFont == LyricsFont.CUSTOM) {
                                misc.importedLyricsFonts.firstOrNull { it.id == misc.selectedLyricsCustomFontId }?.name
                                    ?: "Kalam fallback"
                            } else misc.lyricsFont.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                Text("Built-in fonts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "12 script-focused Google Fonts. Noto Sans is automatically appended as the final glyph fallback for symbols, emoji and scripts not covered by the selected face.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(LyricsFont.entries.filter { it != LyricsFont.CUSTOM }, key = { it.id }) { font ->
                val selected = misc.lyricsFont == font
                Surface(
                    onClick = { viewModel.setLyricsFontSelection(font, null) },
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(font.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "The words should feel like music.",
                                fontFamily = rememberLyricsFontFamily(font),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        RadioButton(selected = selected, onClick = { viewModel.setLyricsFontSelection(font, null) })
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your fonts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("＋ Import font") }
                }
            }
            if (misc.importedLyricsFonts.isEmpty()) {
                item {
                    Text(
                        "Import a .ttf, .otf or .ttc file to add your own typeface.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(misc.importedLyricsFonts, key = { it.id }) { imported ->
                val selected = misc.lyricsFont == LyricsFont.CUSTOM && misc.selectedLyricsCustomFontId == imported.id
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = { viewModel.setLyricsFontSelection(LyricsFont.CUSTOM, imported.id) },
                            color = androidx.compose.ui.graphics.Color.Transparent,
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(imported.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "The words should feel like music.",
                                    fontFamily = rememberLyricsFontFamily(LyricsFont.CUSTOM, imported.filePath),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (selected) Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = {
                            viewModel.setImportedLyricsFonts(misc.importedLyricsFonts.filterNot { it.id == imported.id })
                            if (selected) viewModel.setLyricsFontSelection(LyricsFont.KALAM, null)
                            scope.launch(Dispatchers.IO) { File(imported.filePath).delete() }
                        }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove ${imported.name}")
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = { viewModel.setLyricsFontSelection(LyricsFont.KALAM, null) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text("Use Kalam")
                }
            }
        }
    }
}
