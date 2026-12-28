package app.absentmotion.pc

import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class HandlerTest {
    @Test fun workCanBeTakenBackWhileItRuns() {
        val thread = HandlerThread("handler-test").apply { start() }
        val handler = Handler(thread.looper)
        val work = Runnable { }
        val end = System.nanoTime() + 3_000_000_000L
        try {
            while (System.nanoTime() < end) {
                repeat(4) { handler.post(work) }
                handler.removeCallbacks(work)
            }
        } finally { thread.quitSafely() }
    }

    @Test fun takenBackWorkStaysAwayAndTheRestRuns() {
        val thread = HandlerThread("handler-test").apply { start() }
        val handler = Handler(thread.looper)
        val ran = AtomicInteger()
        val gone = Runnable { ran.addAndGet(100) }
        val done = CountDownLatch(1)
        try {
            handler.postDelayed(gone, 80)
            handler.postDelayed(gone, 120)
            handler.removeCallbacks(gone)
            handler.post { ran.incrementAndGet() }
            handler.postDelayed({ done.countDown() }, 250)
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(1, ran.get())
        } finally { thread.quitSafely() }
    }
}
