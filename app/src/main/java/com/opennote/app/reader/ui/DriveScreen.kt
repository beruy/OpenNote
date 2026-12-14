@file:OptIn(ExperimentalMaterial3Api::class)

package com.opennote.app.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.core.detectFormat
import com.opennote.app.reader.core.replaceFile
import com.opennote.app.reader.drive.DriveApi
import com.opennote.app.reader.drive.DriveAuthException
import com.opennote.app.reader.drive.DriveFile
import com.opennote.app.reader.drive.DrivePage
import com.opennote.app.reader.platform.DriveAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private suspend fun <T> withDriveToken(auth: DriveAuth, call: (String) -> T): T {
    val token = auth.token(false)
    return try {
        withContext(Dispatchers.IO) { call(token) }
    } catch (e: DriveAuthException) {
        val fresh = auth.token(true)
        withContext(Dispatchers.IO) { call(fresh) }
    }
}

private class Download(val name: String) {
    var done by mutableLongStateOf(0L)
    var total by mutableLongStateOf(-1L)
    @Volatile var cancelled = false
}

@Composable
fun DriveScreen(state: AppState) {
    val auth = state.platform.drive
    val scope = rememberCoroutineScope()
    var place by remember { mutableStateOf(DriveApi.Place.MY_DRIVE) }
    val folders = remember { mutableStateListOf<DriveFile>() }
    var searchText by remember { mutableStateOf("") }
    var activeSearch by remember { mutableStateOf("") }
    val files = remember { mutableStateListOf<DriveFile>() }
    var nextPage by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var download by remember { mutableStateOf<Download?>(null) }

    suspend fun loadPage(pageToken: String?) {
        loading = true
        error = null
        try {
            val where = place
            val folderId = folders.lastOrNull()?.id
            val query = activeSearch
            val page: DrivePage = withDriveToken(auth) { token -> DriveApi.list(token, where, folderId, query, pageToken) }
            if (pageToken == null) files.clear()
            files.addAll(page.files.filter { it.isFolder || it.isPdf })
            nextPage = page.nextPageToken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "${Strings.driveError}: ${e.message ?: e::class.simpleName}"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(place, folders.size, activeSearch, reloadKey) {
        loadPage(null)
    }

    fun openDriveFile(file: DriveFile) {
        scope.launch {
            val existing = state.library.findByDrive(file.id)
            if (existing != null && existing.file.isFile && existing.driveModified == file.modifiedTime) {
                state.open(existing)
                return@launch
            }
            val job = Download(file.name)
            download = job
            try {
                val temp = File(state.library.booksDir, ".download-${file.id}.part")
                withDriveToken(auth) { token ->
                    DriveApi.download(token, file.id, temp, { done, total ->
                        job.done = done
                        job.total = total
                    }, { job.cancelled })
                }
                download = null
                // Check the new file before it replaces the copy that already opens.
                val valid = withContext(Dispatchers.IO) { detectFormat(temp) != null }
                if (!valid) {
                    withContext(Dispatchers.IO) { temp.delete() }
                    state.message = Strings.unsupported
                    return@launch
                }
                val target = existing?.file?.takeIf { it.parentFile?.canonicalPath == state.library.booksDir.canonicalPath }
                    ?: state.library.copyTarget(file.name)
                withContext(Dispatchers.IO) { replaceFile(temp, target) }
                state.openFile(target, "drive:${file.id}", file.name, ownCopy = true,
                    driveId = file.id, driveModified = file.modifiedTime)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                // The user cancelled the download.
            } catch (e: Exception) {
                state.message = "${Strings.driveError}: ${e.message ?: e::class.simpleName}"
            } finally {
                download = null
            }
        }
    }

    fun goBack() {
        when {
            activeSearch.isNotEmpty() -> { activeSearch = ""; searchText = "" }
            folders.isNotEmpty() -> folders.removeAt(folders.size - 1)
            else -> state.screen = Screen.Library
        }
    }

    state.platform.BackHandler(enabled = true) { goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::goBack) { Icon(AppIcons.Back, Strings.back) } },
                title = {
                    Text(
                        if (activeSearch.isNotEmpty()) "“$activeSearch”" else folders.lastOrNull()?.name ?: Strings.openDrive,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = { reloadKey++ }) { Icon(AppIcons.Refresh, Strings.refresh) }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text(Strings.search) },
                        leadingIcon = { Icon(AppIcons.Search, null) },
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { activeSearch = searchText.trim() }),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    )
                    Button(onClick = { activeSearch = searchText.trim() }) { Text(Strings.searchButton) }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = place == DriveApi.Place.MY_DRIVE && activeSearch.isEmpty(),
                        onClick = { place = DriveApi.Place.MY_DRIVE; folders.clear(); activeSearch = ""; searchText = "" },
                        label = { Text(Strings.myDrive) },
                    )
                    FilterChip(
                        selected = place == DriveApi.Place.SHARED_WITH_ME && activeSearch.isEmpty(),
                        onClick = { place = DriveApi.Place.SHARED_WITH_ME; folders.clear(); activeSearch = ""; searchText = "" },
                        label = { Text(Strings.sharedWithMe) },
                    )
                    folders.forEachIndexed { index, folder ->
                        TextButton(onClick = { while (folders.size > index + 1) folders.removeAt(folders.size - 1) }) {
                            Text("› ${folder.name}", maxLines = 1)
                        }
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(files, key = { it.id }) { file ->
                        DriveRow(file) {
                            if (file.isFolder) {
                                activeSearch = ""
                                searchText = ""
                                folders.add(file)
                            } else openDriveFile(file)
                        }
                        HorizontalDivider()
                    }
                    if (!loading && files.isEmpty() && error == null) {
                        item { Text(Strings.noDriveFiles, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (loading) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    if (files.isEmpty()) Text(Strings.signingIn, Modifier.padding(top = 8.dp),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    } else if (nextPage != null) {
                        item {
                            TextButton(onClick = { scope.launch { loadPage(nextPage) } }, modifier = Modifier.padding(8.dp)) {
                                Text(Strings.loadMore)
                            }
                        }
                    }
                }
            }
        }
    }

    download?.let { job ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(Strings.downloading) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(job.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (job.total > 0) {
                        LinearProgressIndicator(progress = { job.done.toFloat() / job.total }, modifier = Modifier.fillMaxWidth())
                        Text("${formatSize(job.done)} / ${formatSize(job.total)}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(formatSize(job.done), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {
                    job.cancelled = true
                    download = null
                }) { Text(Strings.cancel) }
            },
        )
    }
}

@Composable
private fun DriveRow(file: DriveFile, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (file.isFolder) AppIcons.Folder else AppIcons.File, null, Modifier.size(28.dp),
            tint = if (file.isFolder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!file.isFolder) {
                val kind = "PDF"
                val size = file.size?.let { " · " + formatSize(it) }.orEmpty()
                val date = file.modifiedTime?.take(10)?.let { " · $it" }.orEmpty()
                Text(kind + size + date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (file.isFolder) Icon(AppIcons.ChevronRight, null)
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(Locale.ROOT, "%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
