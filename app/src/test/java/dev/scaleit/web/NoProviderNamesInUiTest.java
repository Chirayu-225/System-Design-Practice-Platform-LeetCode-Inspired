package dev.scaleit.web;

import dev.scaleit.grading.ErrorMessages;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Learners and admins never see which model or provider graded something; it stays in the database and logs.
 * The privacy page is the exception: people must be able to read which companies receive their answers.
 */
class NoProviderNamesInUiTest {

    private static final Pattern NAMES = Pattern.compile("groq|gemini|gpt-oss|openai|llama|modelLabel|gradeModel",
            Pattern.CASE_INSENSITIVE);

    @Test
    void templatesAndOwnJavaScriptNameNoModelOrProvider() throws IOException {
        Path resources = Path.of("src/main/resources");
        assertTrue(Files.isDirectory(resources.resolve("templates")), "run from the app/ directory");
        List<Path> files;
        try (Stream<Path> walk = Files.walk(resources.resolve("templates"))) {
            files = Stream.concat(walk.filter(Files::isRegularFile).filter(f -> !f.endsWith("privacy.html")), Stream.of(resources.resolve("static/js/app.js"))).toList();
        }
        assertTrue(files.size() > 10);
        for (Path file : files) {
            String text = Files.readString(file);
            assertFalse(NAMES.matcher(text).find(), file + " mentions a model or provider");
        }
    }

    @Test
    void errorMessagesShownToUsersNameNoProvider() {
        for (String code : List.of("UPSTREAM_RATE_LIMITED", "UPSTREAM_UNAVAILABLE", "GRADER_UNREACHABLE", "DEADLINE_EXCEEDED",
                "INVALID_MODEL_OUTPUT", "INVALID_GRADE", "INVALID_RESPONSE", "PROVIDER_CONFIG", "INVALID_TOKEN",
                "CONTRACT_MISMATCH", "INVALID_REQUEST", "RETRIES_EXHAUSTED", "SOMETHING_ELSE")) {
            assertFalse(NAMES.matcher(ErrorMessages.forCode(code)).find(), code);
        }
        assertEquals("The AI service rejected the request. Check the API key settings in .env.", ErrorMessages.forCode("PROVIDER_CONFIG"));
    }
}
