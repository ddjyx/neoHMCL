// SPDX-FileCopyrightText: Copyright (C) 2026 The HMCL Authors
// SPDX-License-Identifier: GPL-3.0-or-later WITH AdditionRef-HMCL
package com.ddjyx.neohmcl.gradle.pack;

import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/// Verifies the real pinned launcher resource layout instead of relying on a mock PE file.
@NotNullByDefault
class WindowsLauncherBrandingTest {
    /// The repository's generated application icons.
    private static final Path ICONS = Path.of(Objects.requireNonNull(System.getProperty("neohmcl.iconDirectory")));

    /// Rebranding keeps the wrapper length, every non-resource byte and the original input intact.
    @Test
    void changesOnlyResourceSection() throws IOException {
        byte[] original;
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/assets/HMCLauncher.exe"))) {
            original = input.readAllBytes();
        }
        byte[] before = original.clone();
        byte[] branded = WindowsLauncherBranding.replaceIcons(original, ICONS);

        assertArrayEquals(before, original);
        assertEquals(original.length, branded.length);
        assertFalse(Arrays.equals(original, branded));
        ByteBuffer pe = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
        int header = pe.getInt(0x3c);
        int optional = header + 24;
        int section = optional + Short.toUnsignedInt(pe.getShort(header + 20));
        int resourceRva = pe.getInt(optional + 96 + 16);
        int resourceSize = pe.getInt(optional + 96 + 20);
        int resourceOffset = -1;
        for (int i = 0; i < Short.toUnsignedInt(pe.getShort(header + 6)); i++) {
            int record = section + 40 * i;
            int delta = resourceRva - pe.getInt(record + 12);
            if (delta >= 0 && (long) delta + resourceSize <= pe.getInt(record + 16)) {
                resourceOffset = pe.getInt(record + 20) + delta;
                break;
            }
        }
        assertTrue(resourceOffset >= 0);
        assertArrayEquals(Arrays.copyOfRange(original, 0, resourceOffset),
                Arrays.copyOfRange(branded, 0, resourceOffset));
        assertArrayEquals(Arrays.copyOfRange(original, resourceOffset + resourceSize, original.length),
                Arrays.copyOfRange(branded, resourceOffset + resourceSize, branded.length));

        // The largest icon is an encoded PNG; verify its bytes are embedded verbatim.
        byte[] png = Files.readAllBytes(ICONS.resolve("icon@8x.png"));
        boolean found = false;
        for (int pos = resourceOffset; pos + png.length <= resourceOffset + resourceSize; pos++) {
            if (Arrays.equals(branded, pos, pos + png.length, png, 0, png.length)) {
                found = true;
                break;
            }
        }
        assertTrue(found, "Branded 256px PNG missing from native launcher");
        assertArrayEquals(branded, WindowsLauncherBranding.replaceIcons(original, ICONS));
    }

    /// Unsupported files fail clearly instead of silently generating an unbranded launcher.
    @Test
    void rejectsInvalidExecutable() {
        assertThrows(IOException.class, () -> WindowsLauncherBranding.replaceIcons(new byte[64], ICONS));
    }
}
