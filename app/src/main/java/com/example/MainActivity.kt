package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.StudyBuddyEngine
import com.example.data.library.BookScraperRepository
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudyVaultDatabase
import com.example.data.remote.FirestoreRepository
import com.example.data.remote.configureAppCheck
import com.example.data.remote.signOut
import com.example.notifications.DeadlineNotificationScheduler
import com.example.notifications.NotificationChannels
import com.example.security.E2eeCryptoManager
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BookVaultScreen
import com.example.ui.screens.PlanCalendarScreen
import com.example.ui.screens.ProgressSecurityScreen
import com.example.ui.screens.StudyGroupsScreen
import com.example.ui.screens.StudyStudioScreen
import com.example.ui.state.StudyVaultViewModel
import com.example.ui.theme.StudyVaultTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.serialization.Serializable

@Serializable
sealed interface StudyRoute {
  @Serializable data object Plan : StudyRoute
  @Serializable data object Studio : StudyRoute
  @Serializable data object Library : StudyRoute
  @Serializable data object Groups : StudyRoute
  @Serializable data object Progress : StudyRoute
}

private data class NavTabItem(
  val route: StudyRoute,
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val tag: String,
)

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase operations
    configureAppCheck(this, intent)
    NotificationChannels.ensureChannels(this)
    enableEdgeToEdge()

    setContent {
      StudyVaultTheme {
        AppNavigation()
      }
    }
  }
}

@Composable
fun AppNavigation() {
  var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

  DisposableEffect(Unit) {
    val listener = FirebaseAuth.AuthStateListener { auth ->
      currentUser = auth.currentUser
    }
    Firebase.auth.addAuthStateListener(listener)
    onDispose { Firebase.auth.removeAuthStateListener(listener) }
  }

  val user = currentUser
  if (user == null) {
    AuthScreen(
      onAuthSuccess = { currentUser = Firebase.auth.currentUser },
    )
  } else {
    key(user.uid) {
      AuthenticatedStudyApp(
        currentUserId = user.uid,
        displayName = user.displayName ?: "Student",
        email = user.email,
      )
    }
  }
}

@Composable
private fun AuthenticatedStudyApp(
  currentUserId: String,
  displayName: String,
  email: String?,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  val vm: StudyVaultViewModel = viewModel(
    key = currentUserId,
    factory = viewModelFactory {
      initializer {
        val app = checkNotNull(this[APPLICATION_KEY]) {
          "APPLICATION_KEY missing from CreationExtras"
        }
        val dbId = app.getString(R.string.firestore_database_id)
        val firestore = FirebaseFirestore.getInstance(dbId)
        val localDb = StudyVaultDatabase.getInstance(app)
        StudyVaultViewModel(
          currentUserId = currentUserId,
          appContext = app.applicationContext,
          dao = localDb.dao(),
          firestoreRepo = FirestoreRepository(firestore),
          prefsRepo = PreferencesRepository(app),
          cryptoManager = E2eeCryptoManager(),
          aiEngine = StudyBuddyEngine(app),
          bookScraper = BookScraperRepository(),
          notificationScheduler = DeadlineNotificationScheduler(app),
        )
      }
    },
  )

  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDest = backStackEntry?.destination

  val snackbarHostState = remember { SnackbarHostState() }
  val banner by vm.banner.collectAsStateWithLifecycle()

  LaunchedEffect(banner) {
    banner?.let {
      snackbarHostState.showSnackbar(it.message)
      vm.dismissBanner()
    }
  }

  val plans by vm.studyPlans.collectAsStateWithLifecycle()
  val notes by vm.notes.collectAsStateWithLifecycle()
  val books by vm.books.collectAsStateWithLifecycle()
  val flashcards by vm.flashcards.collectAsStateWithLifecycle()
  val preferences by vm.preferences.collectAsStateWithLifecycle()
  val analytics by vm.analytics.collectAsStateWithLifecycle()
  val isAiBusy by vm.isAiBusy.collectAsStateWithLifecycle()
  val activeEngine by vm.activeAiEngine.collectAsStateWithLifecycle()
  val localModelStatus by vm.localModelStatus.collectAsStateWithLifecycle()
  val curriculumAdjustment by vm.curriculumAdjustment.collectAsStateWithLifecycle()
  val tutorMessages by vm.tutorMessages.collectAsStateWithLifecycle()
  val streamingTutorReply by vm.streamingTutorReply.collectAsStateWithLifecycle()
  val activeQuiz by vm.activeQuiz.collectAsStateWithLifecycle()
  val repoResults by vm.repoSearchResults.collectAsStateWithLifecycle()
  val isScrapingBusy by vm.isScrapingBusy.collectAsStateWithLifecycle()
  val groupsState by vm.studyGroupsState.collectAsStateWithLifecycle()
  val selectedGroupId by vm.selectedGroupId.collectAsStateWithLifecycle()
  val postsState by vm.selectedGroupPostsState.collectAsStateWithLifecycle()

  val tabs = remember {
    listOf(
      NavTabItem(StudyRoute.Plan, "Plan", Icons.Rounded.CalendarMonth, Icons.Outlined.CalendarMonth, "nav_plan"),
      NavTabItem(StudyRoute.Studio, "Study", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_study"),
      NavTabItem(StudyRoute.Library, "Vault", Icons.Rounded.MenuBook, Icons.Outlined.MenuBook, "nav_vault"),
      NavTabItem(StudyRoute.Groups, "Groups", Icons.Rounded.Groups, Icons.Outlined.Groups, "nav_groups"),
      NavTabItem(StudyRoute.Progress, "Progress", Icons.Rounded.Analytics, Icons.Outlined.Analytics, "nav_progress"),
    )
  }

  fun navigateToTab(route: StudyRoute) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) {
        saveState = true
      }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 680.dp

    Scaffold(
      snackbarHost = { SnackbarHost(snackbarHostState) },
      contentWindowInsets = WindowInsets.navigationBars,
      bottomBar = {
        if (!useRail) {
          NavigationBar(windowInsets = WindowInsets.navigationBars) {
            tabs.forEach { tab ->
              val selected = currentDest?.hasRoute(tab.route::class) == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateToTab(tab.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = tab.label,
                  )
                },
                label = { Text(tab.label, maxLines = 1) },
                modifier = Modifier.testTag(tab.tag),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (useRail) {
          NavigationRail {
            tabs.forEach { tab ->
              val selected = currentDest?.hasRoute(tab.route::class) == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateToTab(tab.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = tab.label,
                  )
                },
                label = { Text(tab.label) },
                modifier = Modifier.testTag(tab.tag),
              )
            }
          }
        }

        NavHost(
          navController = navController,
          startDestination = StudyRoute.Plan,
          modifier = Modifier.weight(1f),
        ) {
          composable<StudyRoute.Plan> {
            PlanCalendarScreen(
              plans = plans,
              preferences = preferences,
              currentStreak = analytics.currentStreakDays,
              isAiBusy = isAiBusy,
              curriculumAdjustment = curriculumAdjustment,
              onAddPlan = { title, subj, due, dur, notify, lead ->
                vm.addStudyPlan(title, subj, due, dur, notify, lead)
              },
              onTogglePlan = vm::toggleStudyPlanCompleted,
              onDeletePlan = vm::deleteStudyPlan,
              onAnalyzeGaps = vm::analyzeKnowledgeGapsAndTunePlan,
              onApplyAdjustment = vm::applyRecommendedSessions,
              onUpdatePreferences = vm::updateAiSchedulePreferences,
            )
          }

          composable<StudyRoute.Studio> {
            StudyStudioScreen(
              notes = notes,
              flashcards = flashcards,
              activeQuiz = activeQuiz,
              tutorMessages = tutorMessages,
              streamingTutorReply = streamingTutorReply,
              isAiBusy = isAiBusy,
              activeEngine = activeEngine,
              localModelStatus = localModelStatus,
              preferences = preferences,
              onSaveNote = vm::saveEncryptedNote,
              onImportNoteFile = vm::importNoteFile,
              onGenerateFlashcards = { subj, text -> vm.generateFlashcardsFromNote(subj, text) },
              onRateFlashcard = vm::rateFlashcard,
              onGenerateQuiz = vm::generateQuiz,
              onSubmitQuiz = vm::submitQuizResults,
              onSendTutorMessage = vm::sendTutorMessage,
              onImportLocalModel = vm::importLocalGemmaModel,
              onTogglePreferLocalGemma = vm::togglePreferLocalGemma,
            )
          }

          composable<StudyRoute.Library> {
            BookVaultScreen(
              books = books,
              repoResults = repoResults,
              isScrapingBusy = isScrapingBusy,
              signedInEmail = email,
              onSearchRepositories = vm::searchOnlineRepositories,
              onIndexBookOffline = vm::indexAndSaveBookOffline,
              onImportLocalFile = vm::importLocalBookFile,
              onBackupExistingBook = vm::backupExistingBookToCloud,
              onDeleteBook = vm::deleteLocalBook,
              onGenerateCardsFromBook = { subj, content ->
                vm.generateFlashcardsFromNote(subj, content)
                navigateToTab(StudyRoute.Studio)
              },
            )
          }

          composable<StudyRoute.Groups> {
            StudyGroupsScreen(
              groupsState = groupsState,
              selectedGroupId = selectedGroupId,
              postsState = postsState,
              onSelectGroup = vm::selectStudyGroup,
              onCreateGroup = vm::createStudyGroup,
              onJoinGroup = vm::joinStudyGroup,
              onCreatePost = vm::createGroupPost,
              onSyncDeadlineToCalendar = vm::syncDeadlinePostToMyCalendar,
            )
          }

          composable<StudyRoute.Progress> {
            ProgressSecurityScreen(
              analytics = analytics,
              preferences = preferences,
              vaultFingerprint = vm.getVaultFingerprint(),
              userDisplayName = displayName,
              userEmail = email,
              onLogStudySession = vm::logStudyMinutes,
              onSaveNotificationSettings = vm::updateNotificationPreferences,
              onConfigureSyncPassphrase = vm::configureE2eeSyncPassphrase,
              onSignOut = {
                signOut(credentialManager, scope)
              },
            )
          }
        }
      }
    }
  }
}
