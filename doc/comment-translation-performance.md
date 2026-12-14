# Comment translation on Pixel 9

Enable **Settings → Translation → Fast offline translation** to use Mozilla’s quantized Bergamot models on Android 9 and newer. NewPipe identifies the source language on the phone and downloads the required language pack on first use. Each installation checks the pinned byte lengths and SHA-256 digests before making the pack available. Later translations read local files. The Korean-to-English and Japanese-to-English packs occupy about 52 MiB each.

NewPipe keeps up to two direction-specific models in memory. Translations between two supported non-English languages go through English. The selected GGUF handles unsupported pairs and failed fast-model requests. The two English target settings use the same English model. Model provenance is available in [Mozilla Remote Settings](https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/translations-models/records). The native build pins [translate-kit v0.1.0](https://github.com/marcosholgado/translate-kit/tree/v0.1.0).

## Device measurements

Measured on the physical Pixel 9 on December 14, 2026, using the debug app and English as the target. The test corpus comprised 23 Korean and Japanese comments, including a 208-character Korean comment. All benchmark passes performed inference directly, bypassing NewPipe’s translated-text cache. Each process translated the corpus four times. The last three passes yielded 69 warm measurements per configuration. p95 uses the nearest rank.

| Native configuration | Warm median | Warm p95 | Warm maximum |
| --- | ---: | ---: | ---: |
| Upstream Bergamot with a new ruy context per matrix multiplication | 227 ms | 463 ms | 470 ms |
| Reused ruy contexts, one thread | 76 ms | 171 ms | 183 ms |
| Reused ruy contexts, two threads | 60 ms | 131 ms | 138 ms |
| Reused ruy contexts, four threads | 105 ms | 252 ms | 427 ms |
| Installed build, two threads and eager model initialization | 59 ms | 130 ms | 137 ms |

The installed build translated the 208-character comment into 415 English characters in 132–137 ms warm. Its first request after a process restart took 789 ms with the pack already on disk. The native library initialized in 27 ms before that request. Model open, including neural-network initialization, took 423 ms for Korean and 492 ms for Japanese in this benchmark. The first downloads on this phone took 3.48 s and 3.32 s respectively.

For a separate length test, complete comments were joined with newlines into inputs of 673 and 1,073 UTF-16 code units. The warm ranges were 362–388 ms for Korean and 530–544 ms for Japanese. The first requests after model eviction or process startup can exceed one second. In a fresh process the same two length-test requests took 1.05 s and 1.25 s including model loading.

The original Gemma 3 1B Q6_K configuration took 2.00 s to open. With the model resident, a 45-character Japanese comment took 3.96 s and the 208-character Korean comment took 8.75 s. Of the latter, 1.32 s went into processing its prompt and the decoder emitted 92 tokens. Shortening the instruction still took 9.84 s for that comment and changed the output. The installed GGUF path keeps the original instructions and reuses their attention cache. A second real comment reused 72 of 85 prompt tokens.

## What appeared in NewPipe

The timed UI path ran from the Translate click handler through the next pre-draw of the translated row. Android’s accessibility hierarchy confirmed that the full output reached the text view. The 208-character row also switched back to the original and restored its cached translation on a second tap.

| Input | Model state at tap | Time to translated row |
| --- | --- | ---: |
| 17 Korean characters | First Korean request | 466 ms |
| 45 Japanese characters | First Japanese request | 481 ms |
| 208 Korean characters | First translation after process restart | 586 ms |
| 208 Korean characters | Korean model resident, comment uncached | 217 ms |

On these UI requests the Korean and Japanese models opened in 296 ms and 323 ms. Whole-app PSS was 360 MiB before the first translation, 543 MiB after Korean and 664 MiB after Japanese. After scrolling to and translating the long comment it was 718 MiB. On the original build the app went from 397 MiB before translation to 2,382 MiB after loading and using Gemma. These are whole-process readings from separate app sessions and include the rest of NewPipe.

Both the smaller Korean v2.1 model (44.0 MB of weights) and the larger v2.0 model (59.5 MB) made proper-name and word-sense errors on the long input. In two alternating standalone runs their warm latencies overlapped (94–105 ms for v2.0 and 99–114 ms for v2.1). The installed model is the smaller Android v2.1 pack.

Additional device checks exercised Korean to German through English (89–108 ms warm), English to Japanese with separate vocabularies (44–45 ms), and Hindi to English with a v1 pack (39–41 ms). Each check used one sentence.

## Repeating the benchmark

Build and install matching app and instrumentation APKs. The benchmark reads a UTF-8 JSON array supplied at runtime and can download missing language packs to the debug app’s private storage. For a smoke test, save these synthetic sentences as `comments.json`.

```json
["도서관은 아침 아홉 시에 문을 엽니다.", "机の上に青い鉛筆が三本あります。"]
```

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
corpus=$(base64 -w0 comments.json)
adb shell am instrument -w \
  -e class org.schabi.newpipe.translation.CommentTranslationBenchmark \
  -e corpus "$corpus" \
  org.schabi.newpipe.debug.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s TranslationBench BergamotTranslator
```

The benchmark logs language pair, model-open time, inference time, total request time and process PSS. To measure a visible row, launch the regular app, tap **Translate** on a fresh comment, and read `adb logcat -d -s CommentTranslate`. The `translationPreDraw` event measures from the click handler to the next pre-draw of the updated text. `adb shell dumpsys meminfo org.schabi.newpipe.debug` gives process PSS and RSS in KiB.
