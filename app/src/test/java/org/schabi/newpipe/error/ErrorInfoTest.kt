package org.schabi.newpipe.error

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.YoutubeMissingStreamUrlsException

class ErrorInfoTest {
    @Test
    fun missingStreamUrlsHaveTheirOwnRetryableMessage() {
        val error = ErrorInfo(YoutubeMissingStreamUrlsException(), UserAction.REQUESTED_STREAM, "")
        assertEquals(R.string.youtube_missing_stream_urls, error.messageStringId)
        assertTrue(error.isRetryable)
    }

    @Test
    fun unrelatedParsingErrorsKeepTheirMessage() {
        val error = ErrorInfo(ParsingException("Invalid markup"), UserAction.REQUESTED_STREAM, "")
        assertEquals(R.string.parsing_error, error.messageStringId)
    }
}
