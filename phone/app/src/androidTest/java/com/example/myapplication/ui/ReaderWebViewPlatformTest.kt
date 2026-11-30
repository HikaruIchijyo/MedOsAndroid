package com.example.myapplication.ui

import android.content.Intent
import android.os.MessageQueue
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory HTML only; lifecycle, main-thread responsiveness, and final idle are bounded. */
@RunWith(AndroidJUnit4::class)
class ReaderWebViewPlatformTest {
    @Test(timeout = 45_000)
    fun local_utd_calculator_runs_form_events_and_validation() {
        val fixture = InstrumentationRegistry.getInstrumentation().context.assets
            .open("utd/synthetic-calculator.html").bufferedReader().use { it.readText() }
        val loaded = CountDownLatch(1)
        withReaderActivity { activity ->
            onMain {
                activity.setContent {
                    MedOSWebView(
                        htmlContent = fixture,
                        localUtdCalculator = true,
                        modifier = Modifier.fillMaxSize(),
                        onScrollPositionChanged = { loaded.countDown() },
                        onTermClicked = {}, onLinkClicked = {},
                    )
                }
            }
            assertTrue("Calculator document must finish loading", loaded.await(10, TimeUnit.SECONDS))
            val reader = onMain { checkNotNull(findWebView(activity.window.decorView)) }
            assertEquals("\"function\"", evaluate(reader, "typeof calculateFixture"))
            assertEquals("\"14,21,\"", evaluate(reader, """
                (function() {
                    var fields = document.getElementById('fixture-calculator').elements;
                    fields.amount.value = '7';
                    fields.amount.dispatchEvent(new Event('change'));
                    var firstResult = fields.result.value;
                    fields.multiplier.value = '3';
                    fields.multiplier.dispatchEvent(new Event('change'));
                    return [firstResult, fields.result.value,
                        document.getElementById('fixture-status').textContent].join(',');
                })();
            """))
            assertEquals("true", evaluate(reader, """
                (function() {
                    var fields = document.getElementById('fixture-calculator').elements;
                    fields.amount.value = '';
                    fields.amount.dispatchEvent(new Event('blur'));
                    return fields.result.value === '' &&
                        document.getElementById('fixture-status').textContent === 'Enter a positive amount';
                })();
            """))
        }
    }

    @Test(timeout = 10_000)
    fun bridge_height_probe_and_section_dispatch_once_to_callbacks_on_main_thread() {
        val delivered = CountDownLatch(2)
        val probes = AtomicInteger()
        val sections = AtomicInteger()
        val probe = AtomicReference<Triple<Int, String, Boolean>>()
        val section = AtomicReference<Triple<String, String, String>>()
        val onMainThread = AtomicReference(true)
        val bridge = MedOSWebInterface(
            onTermClicked = {}, onLinkClicked = {},
            onContentHeightProbe = { height, token, pending ->
                probe.set(Triple(height, token, pending))
                onMainThread.set(onMainThread.get() && Looper.myLooper() == Looper.getMainLooper())
                probes.incrementAndGet()
                delivered.countDown()
            },
            onSectionChanged = { anchor, title, token ->
                section.set(Triple(anchor, title, token))
                onMainThread.set(onMainThread.get() && Looper.myLooper() == Looper.getMainLooper())
                sections.incrementAndGet()
                delivered.countDown()
            },
        )
        bridge.onContentHeightProbe(420, " document-token ", false)
        bridge.onSectionChanged("treatment", "Treatment", "document-token")
        assertTrue("Bridge calls must reach their supplied callbacks", delivered.await(5, TimeUnit.SECONDS))
        onMain { /* Drain callbacks already queued, without invoking the bridge again. */ }
        assertEquals(1, probes.get())
        assertEquals(1, sections.get())
        assertEquals(Triple(420, "document-token", false), probe.get())
        assertEquals(Triple("treatment", "Treatment", "document-token"), section.get())
        assertTrue(onMainThread.get())
    }

    @Test(timeout = 45_000)
    fun reader_without_saved_position_reports_scrolling_after_load() {
        val loaded = CountDownLatch(1)
        val scrolled = CountDownLatch(1)
        val lastPosition = AtomicReference<ReaderScrollPosition?>(null)
        withReaderActivity { activity ->
            onMain {
                activity.setContent {
                    MedOSWebView(
                        htmlContent = "<h1 id='intro'>Introduction</h1>" +
                            (1..80).joinToString("") { "<p>Clinical reference paragraph $it.</p>" },
                        modifier = Modifier.fillMaxSize(),
                        onScrollPositionChanged = {
                            lastPosition.set(it)
                            if (it.maxScrollY > 500) loaded.countDown()
                            if (it.scrollY == 300) scrolled.countDown()
                        },
                        onTermClicked = {},
                        onLinkClicked = {},
                    )
                }
            }
            assertTrue("Loaded reader must report its range without a saved position", loaded.await(10, TimeUnit.SECONDS))
            val reader = onMain { checkNotNull(findWebView(activity.window.decorView)) }
            val originalUrl = onMain { reader.url }
            val originalHeight = onMain { reader.height }
            onMain { reader.scrollTo(0, 300) }
            assertTrue("Reader must report native scrolling", scrolled.await(5, TimeUnit.SECONDS))
            assertTrue(lastPosition.get()!!.progress > 0f)
            onMain {
                assertSame(reader, findWebView(activity.window.decorView))
                assertEquals("Scrolling must not reload the document", originalUrl, reader.url)
                assertEquals("Scrolling must not resize the viewport", originalHeight, reader.height)
            }
        }
    }

    @Test(timeout = 45_000)
    fun encoded_outline_target_reaches_named_anchor_and_reports_current_section() {
        val loaded = CountDownLatch(1)
        val jumped = CountDownLatch(1)
        val section = AtomicReference<String?>(null)
        val target = mutableStateOf<OutlineTarget?>(null)
        withReaderActivity { activity ->
            onMain {
                activity.setContent {
                    MedOSWebView(
                        htmlContent = "<h1 id='intro'>Introduction</h1>" +
                            (1..60).joinToString("") { "<p>Clinical reference paragraph $it.</p>" } +
                            "<a name='clinical anchor'></a><h2 id='treatment'>Treatment</h2>" +
                            (1..30).joinToString("") { "<p>Treatment reference paragraph $it.</p>" },
                        outlineTarget = target.value,
                        modifier = Modifier.fillMaxSize(),
                        onScrollPositionChanged = {
                            if (it.maxScrollY > 500) loaded.countDown()
                        },
                        onSectionChanged = {
                            section.set(it.anchorId)
                            if (it.anchorId == "treatment") jumped.countDown()
                        },
                        onTermClicked = {}, onLinkClicked = {},
                    )
                }
            }
            assertTrue(loaded.await(10, TimeUnit.SECONDS))
            onMain { target.value = OutlineTarget("clinical%20anchor", 1) }
            assertTrue("Encoded named anchor must reach treatment", jumped.await(5, TimeUnit.SECONDS))
            assertEquals("treatment", section.get())
        }
    }

    private fun withReaderActivity(block: (ComponentActivity) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val identity = "reader-platform-test-${java.lang.System.nanoTime()}"
        val activity = AtomicReference<ComponentActivity?>(null)
        val resumed = CountDownLatch(1)
        val destroyed = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { candidate, stage ->
            if (candidate.javaClass == ComponentActivity::class.java && candidate.intent?.action == identity) {
                activity.set(candidate as ComponentActivity)
                if (stage == Stage.RESUMED) resumed.countDown()
                if (stage == Stage.DESTROYED) destroyed.countDown()
            }
        }
        var failure: Throwable? = null
        fun record(error: Throwable) {
            if (failure == null) failure = error else failure!!.addSuppressed(error)
        }
        try {
            onMain {
                monitor.addLifecycleCallback(callback)
                context.startActivity(Intent(context, ComponentActivity::class.java)
                    .setAction(identity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            assertTrue("Reader test Activity must resume", resumed.await(10, TimeUnit.SECONDS))
            block(checkNotNull(activity.get()))
        } catch (error: Throwable) {
            record(error)
        }
        try {
            activity.get()?.let { current ->
                onMain {
                    disposeComposition(current.window.decorView)
                    if (current.isDestroyed) destroyed.countDown() else current.finish()
                }
                assertTrue("Reader test Activity must be destroyed", destroyed.await(5, TimeUnit.SECONDS))
            }
        } catch (error: Throwable) {
            record(error)
        } finally {
            try { onMain { monitor.removeLifecycleCallback(callback) } }
            catch (error: Throwable) { record(error) }
        }
        // This catches the former bridge self-posting loop without an unbounded
        // Instrumentation.waitForIdleSync that could replace the original assertion.
        try { assertMainQueueBecomesIdle() } catch (error: Throwable) { record(error) }
        failure?.let { throw it }
    }

    private fun assertMainQueueBecomesIdle() {
        val idle = CountDownLatch(1)
        val queue = Looper.getMainLooper().queue
        val callback = MessageQueue.IdleHandler { idle.countDown(); false }
        try {
            onMain { queue.addIdleHandler(callback) }
            assertTrue("Reader teardown must leave the main queue idle", idle.await(5, TimeUnit.SECONDS))
        } finally {
            onMain { queue.removeIdleHandler(callback) }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val completed = CountDownLatch(1)
        val result = AtomicReference<T>()
        val failure = AtomicReference<Throwable?>(null)
        val handler = Handler(Looper.getMainLooper())
        val action = Runnable {
            try { result.set(block()) } catch (error: Throwable) { failure.set(error) }
            finally { completed.countDown() }
        }
        handler.post(action)
        val responded = completed.await(5, TimeUnit.SECONDS)
        if (!responded) handler.removeCallbacks(action)
        assertTrue("Reader's main thread must respond within five seconds", responded)
        failure.get()?.let { throw it }
        return result.get()
    }

    private fun evaluate(reader: WebView, script: String): String {
        val completed = CountDownLatch(1)
        val result = AtomicReference<String>()
        onMain { reader.evaluateJavascript(script) { result.set(it); completed.countDown() } }
        assertTrue("Calculator JavaScript must respond", completed.await(5, TimeUnit.SECONDS))
        return result.get()
    }

    private fun disposeComposition(view: View) {
        if (view is AbstractComposeView) view.disposeComposition()
        if (view is ViewGroup) for (index in 0 until view.childCount) disposeComposition(view.getChildAt(index))
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
