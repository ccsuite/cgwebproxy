package ccsuite.cgwebproxy;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImagesTest {
    @Test
    void sameSecondSamePrefixKeepsBothImages(@TempDir Path dir) throws Exception {
        var a = Images.write(dir, "aaaaaaaa-1111-test", 0, ".png", new byte[]{1});
        var b = Images.write(dir, "aaaaaaaa-2222-test", 0, ".png", new byte[]{2});
        assertNotEquals(a, b);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(a));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(b));
    }

    @Test
    void identicalInputsNeverOverwrite(@TempDir Path dir) throws Exception {
        var seen = new java.util.HashSet<Path>();
        for (var i = 0; i < 50; i++) {
            var p = Images.write(dir, "aaaaaaaa-1111", 0, ".png", new byte[]{(byte) i});
            assertTrue(seen.add(p));
            assertArrayEquals(new byte[]{(byte) i}, Files.readAllBytes(p));
        }
    }
}
