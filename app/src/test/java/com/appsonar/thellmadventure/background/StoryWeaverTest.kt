package com.appsonar.thellmadventure.background

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.background.StoryWeaver.State
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class StoryWeaverTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val job = StoryWeaver.Job(
        Frame.baseStory("mondstation"),
        listOf(Frame.IntakeAnswer("Was fühlst du?", "still", "Die Geschichte bleibt ruhig.")),
    )
    private val original = StoryWeaver.synthesis

    @Before
    fun setup() {
        SaveStore.resetForTest()
        StoryWeaver.acknowledge()
    }

    @After
    fun teardown() {
        StoryWeaver.synthesis = original
        StoryWeaver.acknowledge()
    }

    private fun awaitState(matches: (State) -> Boolean): State =
        runBlocking { withTimeout(5_000) { StoryWeaver.state.first(matches) } }

    @Test
    fun `finished world is already available as a save game`() {
        StoryWeaver.synthesis = { _, a -> DemoWorld.newSave(a.answers.single().answer) }

        StoryWeaver.start(context, job)
        val done = awaitState { it is State.Done } as State.Done

        SaveStore.resetForTest() // from disk, not from memory
        assertEquals("still", SaveStore.get(context, done.saveId)?.name)
    }

    @Test
    fun `no second call starts during weaving`() {
        val next = CountDownLatch(1)
        val calls = AtomicInteger()
        StoryWeaver.synthesis = { _, _ -> calls.incrementAndGet(); next.await(); DemoWorld.newSave("A") }

        StoryWeaver.start(context, job)
        StoryWeaver.start(context, job)
        StoryWeaver.acknowledge() // discards nothing that is running
        assertTrue(StoryWeaver.state.value is State.Weaving)
        next.countDown()
        awaitState { it is State.Done }

        assertEquals(1, calls.get())
    }

    @Test
    fun `failure keeps the job and can be retried`() {
        StoryWeaver.synthesis = { _, _ -> error("Netz weg") }
        StoryWeaver.start(context, job)
        val failed = awaitState { it is State.Failed } as State.Failed
        assertEquals("Netz weg", failed.reason.message)

        StoryWeaver.synthesis = { _, _ -> DemoWorld.newSave("B") }
        StoryWeaver.start(context, failed.job)
        assertNotNull(awaitState { it is State.Done })
    }
}
