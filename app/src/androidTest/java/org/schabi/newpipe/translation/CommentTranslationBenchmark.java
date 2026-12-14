package org.schabi.newpipe.translation;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.Debug;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** Opt-in device benchmark. Pass comments as a Base64-encoded JSON array in the corpus argument. */
public class CommentTranslationBenchmark {
    @Test
    public void translateUncachedComments() throws Exception {
        final String corpus = InstrumentationRegistry.getArguments().getString("corpus");
        assumeTrue(corpus != null);
        final JSONArray comments = new JSONArray(new String(Base64.decode(corpus, Base64.DEFAULT),
                StandardCharsets.UTF_8));
        assertTrue(comments.length() > 0);
        final String target = InstrumentationRegistry.getArguments()
                .getString("target", "English (US)");
        final long initialPss = Debug.getPss();
        final long start = SystemClock.elapsedRealtime();
        final BergamotTranslator engine = new BergamotTranslator(
                InstrumentationRegistry.getInstrumentation().getTargetContext());
        Log.i("TranslationBench", "initMs=" + (SystemClock.elapsedRealtime() - start)
                + " initialPssKiB=" + initialPss);
        try {
            for (int pass = 0; pass < 4; pass++) {
                for (int i = 0; i < comments.length(); i++) {
                    final String source = comments.getString(i);
                    final long before = SystemClock.elapsedRealtime();
                    final String result = engine.translateComment(source, target);
                    final long elapsed = SystemClock.elapsedRealtime() - before;
                    assertNotNull("No fast model for comment " + i, result);
                    assertTrue("No translated text for comment " + i,
                            !result.isBlank() && !source.equals(result));
                    Log.i("TranslationBench", "pass=" + pass + " sample=" + i
                            + " chars=" + source.length() + " outChars=" + result.length()
                            + " elapsedMs=" + elapsed);
                }
                Log.i("TranslationBench", "pass=" + pass + " pssKiB=" + Debug.getPss());
            }
        } finally {
            engine.release();
        }
    }
}
