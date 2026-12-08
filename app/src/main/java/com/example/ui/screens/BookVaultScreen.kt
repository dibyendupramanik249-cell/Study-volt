package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.library.ScrapedBookCandidate
import com.example.ui.state.DecryptedBookUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookVaultScreen(
  books: List<DecryptedBookUi>,
  repoResults: List<ScrapedBookCandidate>,
  isScrapingBusy: Boolean,
  signedInEmail: String?,
  onSearchRepositories: (String, String) -> Unit,
  onIndexBookOffline: (ScrapedBookCandidate, Boolean) -> Unit,
  onImportLocalFile: (Uri, String, Boolean) -> Unit,
  onBackupExistingBook: (DecryptedBookUi) -> Unit,
  onDeleteBook: (String) -> Unit,
  onGenerateCardsFromBook: (String, String) -> Unit,
) {
  var vaultQuery by remember { mutableStateOf("") }
  var selectedSubject by remember { mutableStateOf("All") }
  var repoQuery by remember { mutableStateOf("") }
  var repoSubject by remember { mutableStateOf("Computer Science") }
  var autoBackupToFirebase by remember { mutableStateOf(true) }
  var openedBook by remember { mutableStateOf<DecryptedBookUi?>(null) }

  val fileLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
    onResult = { uri ->
      if (uri != null) {
        onImportLocalFile(uri, repoSubject, autoBackupToFirebase)
      }
    },
  )

  if (openedBook != null) {
    BackHandler { openedBook = null }
    val book = openedBook!!
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text(book.title, maxLines = 1) },
          navigationIcon = {
            IconButton(onClick = { openedBook = null }) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close reader")
            }
          },
          actions = {
            IconButton(onClick = { onGenerateCardsFromBook(book.subject, book.content) }) {
              Icon(Icons.Rounded.AutoAwesome, contentDescription = "Generate flashcards from book")
            }
          },
        )
      },
    ) { innerPadding ->
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .verticalScroll(rememberScrollState())
          .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = "${book.author} • ${book.subject} • ${book.sourceRepo}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = "AES-256-GCM Verified • SHA-256: ${book.checksum.take(16)}...",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.tertiary,
        )
        Text(
          text = book.content,
          style = MaterialTheme.typography.bodyLarge,
        )
      }
    }
    return
  }

  val subjects = remember(books) {
    listOf("All") + books.map { it.subject }.distinct().sorted()
  }

  val filteredBooks = remember(books, vaultQuery, selectedSubject) {
    books.filter { book ->
      val matchesSubj = selectedSubject == "All" || book.subject.equals(selectedSubject, ignoreCase = true)
      val matchesQuery = vaultQuery.isBlank() ||
        book.title.contains(vaultQuery, ignoreCase = true) ||
        book.author.contains(vaultQuery, ignoreCase = true) ||
        book.subject.contains(vaultQuery, ignoreCase = true)
      matchesSubj && matchesQuery
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Encrypted Book Vault", style = MaterialTheme.typography.headlineMedium)
        Text(
          text = "Offline AES-256-GCM library • Firebase backup account: ${signedInEmail ?: "Signed in"}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    // Online Curriculum Repository Scraper Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Find & Index Open Curriculum Books",
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            text = "No PDF needed — indexes books from Gutendex, Open Library & arXiv directly into your encrypted offline database.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = repoQuery,
            onValueChange = { repoQuery = it },
            label = { Text("Search topic, book title, or author (e.g. Calculus, Algorithms)") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("repo_search_input"),
          )
          OutlinedTextField(
            value = repoSubject,
            onValueChange = { repoSubject = it },
            label = { Text("Organize under Subject") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "E2EE Firebase Cloud Backup",
              style = MaterialTheme.typography.bodyMedium,
            )
            Switch(
              checked = autoBackupToFirebase,
              onCheckedChange = { autoBackupToFirebase = it },
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onSearchRepositories(repoQuery, repoSubject) },
              enabled = !isScrapingBusy,
              modifier = Modifier
                .weight(1f)
                .testTag("search_open_repos_button"),
            ) {
              if (isScrapingBusy) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(6.dp))
                Text("Indexing...")
              } else {
                Text("Search Repositories")
              }
            }
            OutlinedButton(
              onClick = { fileLauncher.launch(arrayOf("application/pdf", "text/plain", "text/markdown")) },
              modifier = Modifier.testTag("import_local_book_button"),
            ) {
              Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("PDF/TXT")
            }
          }
        }
      }
    }

    if (repoResults.isNotEmpty()) {
      item {
        Text(
          text = "Repository Index Results (${repoResults.size})",
          style = MaterialTheme.typography.titleMedium,
        )
      }
      items(repoResults, key = { it.externalId }) { candidate ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = candidate.sourceRepo,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = candidate.subject,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
              )
            }
            Text(candidate.title, style = MaterialTheme.typography.titleMedium)
            Text(
              text = candidate.author,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = candidate.summary.take(150),
              style = MaterialTheme.typography.bodyMedium,
            )
            Button(
              onClick = { onIndexBookOffline(candidate, autoBackupToFirebase) },
              enabled = !isScrapingBusy,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("save_scraped_${candidate.externalId}"),
            ) {
              Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                if (autoBackupToFirebase) "Save Encrypted Offline + Firebase Backup"
                else "Save Encrypted Offline",
              )
            }
          }
        }
      }
    }

    // Local Encrypted Vault Search & Subject Filter
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Offline Encrypted Library (${books.size})", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
          value = vaultQuery,
          onValueChange = { vaultQuery = it },
          placeholder = { Text("Search your offline books...") },
          leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("vault_filter_input"),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(subjects) { subj ->
            FilterChip(
              selected = selectedSubject == subj,
              onClick = { selectedSubject = subj },
              label = { Text(subj) },
            )
          }
        }
      }
    }

    if (filteredBooks.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Image(
              painter = painterResource(id = R.drawable.img_vault_books_1796721531587),
              contentDescription = "Encrypted curriculum book vault illustration",
              contentScale = ContentScale.Crop,
              modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(16.dp)),
            )
            Text("Your Encrypted Vault is Ready", style = MaterialTheme.typography.titleMedium)
            Text(
              text = "Search open repositories above or import a local PDF/TXT textbook. Every book is stored with AES-256-GCM encryption.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(filteredBooks, key = { it.id }) { book ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { openedBook = book }
            .testTag("vault_book_${book.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.MenuBook, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(book.subject, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
              }
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                  imageVector = if (book.cloudSynced) Icons.Rounded.CloudDone else Icons.Rounded.Lock,
                  contentDescription = if (book.cloudSynced) "Backed up to Firebase" else "Encrypted offline only",
                  tint = MaterialTheme.colorScheme.tertiary,
                  modifier = Modifier.size(18.dp),
                )
                IconButton(onClick = { onDeleteBook(book.id) }) {
                  Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove book")
                }
              }
            }
            Text(book.title, style = MaterialTheme.typography.titleMedium)
            Text(
              text = "${book.author} • ${book.sourceRepo}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = { openedBook = book },
                modifier = Modifier.weight(1f),
              ) {
                Text("Read Offline")
              }
              if (!book.cloudSynced) {
                Button(
                  onClick = { onBackupExistingBook(book) },
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Cloud Backup")
                }
              }
            }
          }
        }
      }
    }
  }
}
