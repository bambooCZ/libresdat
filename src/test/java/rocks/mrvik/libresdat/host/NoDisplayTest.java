package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Pojistka: testy běží bez displeje (pom.xml, surefire), takže dialog hostu skončí chybou
 * a nikdy nečeká na uživatele. Kdyby tenhle test selhal, jiné testy by mohly otevírat okna.
 */
class NoDisplayTest {

    @Test
    void dialogsCannotOpenInTests() {
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertThrows(Dialogs.Unavailable.class, () -> Dialogs.error("Test nesmí otevřít okno.")));
    }
}
