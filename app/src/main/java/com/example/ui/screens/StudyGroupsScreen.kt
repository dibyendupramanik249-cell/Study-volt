package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.remote.GroupPostDto
import com.example.data.remote.StudyGroupDto
import com.example.ui.state.StreamState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyGroupsScreen(
  groupsState: StreamState<List<StudyGroupDto>>,
  selectedGroupId: String?,
  postsState: StreamState<List<GroupPostDto>>,
  onSelectGroup: (String?) -> Unit,
  onCreateGroup: (String, String, String) -> Unit,
  onJoinGroup: (String) -> Unit,
  onCreatePost: (StudyGroupDto, String, String, String, Long?) -> Unit,
  onSyncDeadlineToCalendar: (StudyGroupDto, GroupPostDto) -> Unit,
) {
  var showCreateDialog by remember { mutableStateOf(false) }
  var showJoinDialog by remember { mutableStateOf(false) }
  var showNewPostDialog by remember { mutableStateOf(false) }

  val groups = (groupsState as? StreamState.Success)?.data.orEmpty()
  val activeGroup = groups.firstOrNull { it.id == selectedGroupId }

  if (activeGroup != null) {
    BackHandler { onSelectGroup(null) }
    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Column {
              Text(activeGroup.name, maxLines = 1)
              Text(
                text = "${activeGroup.subject} • Code: ${activeGroup.inviteCode}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          },
          navigationIcon = {
            IconButton(onClick = { onSelectGroup(null) }) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to groups")
            }
          },
          actions = {
            Button(
              onClick = { showNewPostDialog = true },
              modifier = Modifier
                .padding(end = 8.dp)
                .testTag("new_group_post_button"),
            ) {
              Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Post")
            }
          },
        )
      },
    ) { innerPadding ->
      when (postsState) {
        is StreamState.Loading -> {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
        }
        is StreamState.Error -> {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding)
              .padding(24.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(postsState.message, color = MaterialTheme.colorScheme.error)
          }
        }
        is StreamState.Success -> {
          val posts = postsState.data
          LazyColumn(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            if (posts.isEmpty()) {
              item {
                Card(
                  colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text("Discussion Board Ready", style = MaterialTheme.typography.titleMedium)
                    Text(
                      text = "Share notes, start a discussion thread, or post a group calendar deadline. Invite friends with code ${activeGroup.inviteCode}.",
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            } else {
              items(posts, key = { it.id }) { post ->
                Card(
                  colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp),
                      ) {
                        Text(
                          text = post.postType,
                          style = MaterialTheme.typography.labelSmall,
                          color = MaterialTheme.colorScheme.onPrimaryContainer,
                          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                      }
                      Text(
                        text = post.authorName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                    Text(post.title, style = MaterialTheme.typography.titleMedium)
                    Text(post.body, style = MaterialTheme.typography.bodyMedium)
                    if (post.postType == "DEADLINE") {
                      OutlinedButton(
                        onClick = { onSyncDeadlineToCalendar(activeGroup, post) },
                        modifier = Modifier.fillMaxWidth(),
                      ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Deadline to My Calendar")
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

    if (showNewPostDialog) {
      NewGroupPostDialog(
        onDismiss = { showNewPostDialog = false },
        onPost = { title, body, type ->
          val dueMillis = if (type == "DEADLINE") System.currentTimeMillis() + 86_400_000L else null
          onCreatePost(activeGroup, title, body, type, dueMillis)
          showNewPostDialog = false
        },
      )
    }
    return
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Collaborative Study Groups", style = MaterialTheme.typography.headlineMedium)
        Text(
          text = "Share notes, real-time discussions & synchronized group deadlines",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { showCreateDialog = true },
          modifier = Modifier
            .weight(1f)
            .testTag("create_group_button"),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Create Group")
        }
        OutlinedButton(
          onClick = { showJoinDialog = true },
          modifier = Modifier
            .weight(1f)
            .testTag("join_group_button"),
        ) {
          Icon(Icons.Rounded.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Join by Code")
        }
      }
    }

    when (groupsState) {
      is StreamState.Loading -> {
        item {
          Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
          }
        }
      }
      is StreamState.Error -> {
        item {
          Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
            Text(
              text = groupsState.message,
              color = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.padding(14.dp),
            )
          }
        }
      }
      is StreamState.Success -> {
        if (groups.isEmpty()) {
          item {
            Card(
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Groups,
                  contentDescription = "No groups yet",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(40.dp),
                )
                Text("No Study Groups Yet", style = MaterialTheme.typography.titleMedium)
                Text(
                  text = "Create a group to get a 6-character invite code or join an existing classmate group.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        } else {
          items(groups, key = { it.id }) { grp ->
            Card(
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelectGroup(grp.id) }
                .testTag("group_card_${grp.id}"),
            ) {
              Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Surface(
                  color = MaterialTheme.colorScheme.primaryContainer,
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.size(46.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      Icons.Rounded.Forum,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                  }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                  Text(grp.name, style = MaterialTheme.typography.titleMedium)
                  Text(
                    text = "${grp.subject} • ${grp.memberUids.size} members • Code: ${grp.inviteCode}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  if (grp.description.isNotBlank()) {
                    Text(
                      text = grp.description,
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (showCreateDialog) {
    CreateGroupDialog(
      onDismiss = { showCreateDialog = false },
      onCreate = { name, subj, desc ->
        onCreateGroup(name, subj, desc)
        showCreateDialog = false
      },
    )
  }

  if (showJoinDialog) {
    JoinGroupDialog(
      onDismiss = { showJoinDialog = false },
      onJoin = { code ->
        onJoinGroup(code)
        showJoinDialog = false
      },
    )
  }
}

@Composable
private fun CreateGroupDialog(
  onDismiss: () -> Unit,
  onCreate: (String, String, String) -> Unit,
) {
  var name by remember { mutableStateOf("") }
  var subject by remember { mutableStateOf("Mathematics") }
  var desc by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Create Study Group") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Group Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("group_name_input"),
        )
        OutlinedTextField(
          value = subject,
          onValueChange = { subject = it },
          label = { Text("Subject") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = desc,
          onValueChange = { desc = it },
          label = { Text("Description") },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onCreate(name, subject, desc) },
        enabled = name.isNotBlank(),
        modifier = Modifier.testTag("confirm_create_group_button"),
      ) {
        Text("Create")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun JoinGroupDialog(
  onDismiss: () -> Unit,
  onJoin: (String) -> Unit,
) {
  var code by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Join Study Group") },
    text = {
      OutlinedTextField(
        value = code,
        onValueChange = { code = it.uppercase() },
        label = { Text("6-Character Invite Code") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("join_group_code_input"),
      )
    },
    confirmButton = {
      Button(
        onClick = { onJoin(code) },
        enabled = code.trim().length >= 4,
        modifier = Modifier.testTag("confirm_join_group_button"),
      ) {
        Text("Join")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun NewGroupPostDialog(
  onDismiss: () -> Unit,
  onPost: (String, String, String) -> Unit,
) {
  var title by remember { mutableStateOf("") }
  var body by remember { mutableStateOf("") }
  var postType by remember { mutableStateOf("DISCUSSION") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Post to Group Board") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf("DISCUSSION", "NOTE", "DEADLINE").forEach { t ->
            FilterChip(
              selected = postType == t,
              onClick = { postType = t },
              label = { Text(t) },
            )
          }
        }
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Title") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = body,
          onValueChange = { body = it },
          label = { Text("Message or shared study note") },
          minLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onPost(title, body, postType) },
        enabled = title.isNotBlank() && body.isNotBlank(),
      ) {
        Text("Publish")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
