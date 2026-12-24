package com.securepay.exception;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** A visitor who closes the page before the answer arrives is normal; a real fault must still reach the log. */
@ExtendWith(OutputCaptureExtension.class)
class ClientHangUpTest {

    @RestController
    static class Pages {
        @GetMapping("/closed")
        String closed() throws IOException {
            throw new AsyncRequestNotUsableException("ServletOutputStream failed to write", new IOException("Broken pipe"));
        }

        @GetMapping("/broken")
        String broken() {
            throw new IllegalStateException("a real fault");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Pages())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void aClosedConnectionIsNotLoggedAsAServerError(CapturedOutput log) throws Exception {
        mvc.perform(get("/closed")).andExpect(content().string(""));
        assertThat(log).doesNotContain("Unhandled error");
    }

    @Test
    void aRealFaultStillIs(CapturedOutput log) throws Exception {
        mvc.perform(get("/broken"));
        assertThat(log).contains("Unhandled error").contains("a real fault");
    }
}
