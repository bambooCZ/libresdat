package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Název dokumentu dodává stránka: pro zobrazení a návrh souboru se čistí. */
class SigningRequestTest {

    private static SigningRequest named(String name) {
        return new SigningRequest("https://sdatt.cnb.cz", "TEST", null, name, new byte[] {1, 2, 3});
    }

    @Test
    void controlAndDirectionCharactersAreNotShown() {
        assertEquals("a?b?c.xml", named("a\nb\u202Ec.xml").displayName());
    }

    @Test
    void longNameIsShortened() {
        String shown = named("x".repeat(500)).displayName();
        assertEquals(201, shown.length());
        assertTrue(shown.endsWith("…"));
    }

    @Test
    void suggestedFileNameIsOnlyTheLastPart() {
        assertEquals("passwd", named("../../etc/passwd").suggestedFileName());
        assertEquals("zprava.xml", named("C:\\data\\zprava.xml").suggestedFileName());
        assertEquals("zprava.xml", named("zprava.xml").suggestedFileName());
    }

    @Test
    void unusableNameGetsDefault() {
        assertEquals("data-k-podpisu.bin", named("").suggestedFileName());
        assertEquals("data-k-podpisu.bin", named("dir/").suggestedFileName());
        assertEquals("data-k-podpisu.bin", named("..").suggestedFileName());
    }

    @Test
    void dataDigestIsSha256() {
        assertEquals("03 90 58 C6 F2 C0 CB 49 2C 53 3B 0A 4D 14 EF 77 CC 0F 78 AB CC CE D5 28 7D 84 A1 A2 01 1C FB 81",
                named("a").dataSha256());
    }
}
