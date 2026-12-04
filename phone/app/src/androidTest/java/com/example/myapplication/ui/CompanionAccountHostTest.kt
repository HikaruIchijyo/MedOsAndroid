package com.example.myapplication.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.myapplication.data.CompanionProfile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CompanionAccountHostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun unreadable_profile_can_open_its_own_unfinished_code_without_opening_the_account() {
        val base = compose.activity
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(base.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefix = "test_acls_recovery_" + java.lang.System.nanoTime()
        val opened = mutableSetOf<String>()
        val fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences(prefix + name, mode).also { opened.add(prefix + name) }
        }
        try {
            val namespace = "a".repeat(64)
            fixture.getSharedPreferences("medos_companion_secure", 0).edit()
                .putString("profile", "synthetic unreadable profile").putString("namespace", namespace).commit()
            val account = com.example.myapplication.data.CompanionAccounts.context(fixture, namespace)
            val session = com.example.myapplication.data.CodeSession("fixture", "cardiac-arrest",
                java.lang.System.currentTimeMillis(), currentNodeId = "start")
            assertTrue(com.example.myapplication.data.AclsStore.saveActive(account, session))
            compose.setContent {
                CompositionLocalProvider(LocalContext provides fixture) {
                    CompanionAccountHost { Text("personal content") }
                }
            }
            compose.onNodeWithText("Resume active ACLS code").performClick()
            compose.onNodeWithContentDescription("Open quick actions").assertExists()
            compose.onNodeWithText("personal content").assertDoesNotExist()
            assertEquals("fixture", com.example.myapplication.data.AclsStore.loadAnyActive(account)?.id)
        } finally { opened.forEach(base::deleteSharedPreferences) }
    }

    @Test fun each_account_reopens_its_own_theme_after_recreation() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "test_account_theme_" + java.lang.System.nanoTime()
        val names = mutableSetOf<String>()
        val fixture = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences(prefix + name, mode).also { names.add(prefix + name) }
        }
        var namespace by mutableStateOf("a".repeat(64))
        var launch by mutableIntStateOf(0)
        try {
            compose.setContent {
                key(launch, namespace) {
                    val scoped = remember { com.example.myapplication.data.CompanionAccounts.context(fixture, namespace) }
                    CompositionLocalProvider(LocalContext provides scoped) {
                        com.example.myapplication.AccountTheme { themeMode, onThemeModeChange ->
                            val dark = themeMode != com.example.myapplication.data.ThemeMode.Light
                            androidx.compose.material3.Button(
                                onClick = {
                                    onThemeModeChange(
                                        if (dark) com.example.myapplication.data.ThemeMode.Light
                                        else com.example.myapplication.data.ThemeMode.Dark
                                    )
                                }
                            ) { Text(if (dark) "dark" else "light") }
                        }
                    }
                }
            }
            compose.onNodeWithText("dark").performClick()
            compose.onNodeWithText("light").assertExists()
            compose.runOnIdle { namespace = "b".repeat(64) }
            compose.onNodeWithText("dark").assertExists()
            compose.runOnIdle { namespace = "a".repeat(64); launch++ }
            compose.onNodeWithText("light").assertExists()
            assertFalse(fixture.getSharedPreferences("medos_prefs", 0).contains("dark_theme"))
        } finally { names.forEach(base::deleteSharedPreferences) }
    }

    @Test fun notification_settings_return_refreshes_under_the_account_context() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val account = com.example.myapplication.data.CompanionAccounts.context(base, "a".repeat(64))
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry(this)
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        var settingsEnabled = true
        var displayed by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalContext provides account, androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                ObserveAclsNotificationResume { displayed = settingsEnabled }
                Text(if (displayed) "available" else "disabled")
            }
        }
        compose.runOnIdle { owner.registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        compose.onNodeWithText("available").assertExists()
        compose.runOnIdle {
            owner.registry.currentState = androidx.lifecycle.Lifecycle.State.CREATED
            settingsEnabled = false
            owner.registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        }
        compose.onNodeWithText("disabled").assertExists()
    }

    @Test fun changing_accounts_replaces_saved_ui_and_keeps_delayed_writes_in_the_old_store() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "test_account_host_" + java.lang.System.nanoTime()
        val opened = mutableSetOf<String>()
        val fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode).also { opened.add(prefix + name) }
        }
        fun profile(owner: String) = CompanionProfile("a".repeat(32), owner, "b".repeat(32),
            "https://192.168.1.10:8043", "c".repeat(64), "d".repeat(43), owner.first().toString().repeat(64))
        var selected = profile("a@medos")
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        var captured: Context? = null
        try {
            compose.setContent {
                CompositionLocalProvider(LocalContext provides fixture) {
                    CompanionAccountHost(loadProfile = { if (selected.owner == "b@medos") hold.await(); selected }) {
                        val context = LocalContext.current
                        SideEffect { captured = context }
                        var draft by rememberSaveable { mutableStateOf("") }
                        Column {
                            Text("Visible: " + context.getSharedPreferences("medos_recents", 0).getString("secret", "empty"))
                            OutlinedTextField(draft, { draft = it }, label = { Text("Unsaved note") })
                        }
                    }
                }
            }
            compose.onNodeWithText("Unsaved note").performTextInput("Private A draft")
            val a = captured!!
            compose.runOnIdle {
                a.getSharedPreferences("medos_recents", 0).edit().putString("secret", "A history").commit()
                selected = profile("b@medos")
                fixture.getSharedPreferences("medos_companion_secure", 0).edit().putString("profile", "fixture revision 2").commit()
            }
            compose.onNodeWithText("Unsaved note").assertDoesNotExist()
            hold.complete(Unit)
            compose.waitUntil(5000) { captured !== a }
            compose.onNodeWithText("Visible: empty").assertExists()
            compose.onNodeWithText("Unsaved note").assertTextContains("", substring = false)
            assertFalse(compose.onAllNodesWithText("Private A draft").fetchSemanticsNodes().isNotEmpty())
            a.getSharedPreferences("medos_recents", 0).edit().putString("delayed", "A later write").commit()
            assertFalse(captured!!.getSharedPreferences("medos_recents", 0).contains("delayed"))
        } finally { opened.forEach(base::deleteSharedPreferences) }
    }
}
