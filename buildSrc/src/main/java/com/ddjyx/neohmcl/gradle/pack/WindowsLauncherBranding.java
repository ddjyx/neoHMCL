// SPDX-FileCopyrightText: Copyright (C) 2026 The HMCL Authors
// SPDX-License-Identifier: GPL-3.0-or-later WITH AdditionRef-HMCL
package com.ddjyx.neohmcl.gradle.pack;

import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/// Replaces only the icon resources of the unsigned upstream Windows launcher.
/// The executable code, version information, manifest and resource locations are
/// left intact. An incompatible upstream resource layout fails the build rather
/// than silently producing a broken executable.
@NotNullByDefault
public final class WindowsLauncherBranding {
    /// Windows PE resource type for individual icon images.
    private static final int RT_ICON = 3;
    /// Windows PE resource type for grouped icon directories.
    private static final int RT_GROUP_ICON = 14;

    /// No instances.
    private WindowsLauncherBranding() {}

    /// Rebrands the pinned launcher using the four resolutions in the application assets.
    public static byte[] replaceIcons(byte[] original, Path images) throws IOException {
        byte[] result = original.clone();
        try {
            ByteBuffer pe = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
            require(u16(pe, 0) == 0x5a4d, "missing MZ header");
            int header = pe.getInt(0x3c);
            require(pe.getInt(header) == 0x4550, "missing PE header");
            int optional = header + 24;
            require(u16(pe, optional) == 0x10b, "expected PE32");
            require(pe.getInt(optional + 64) == 0, "nonzero PE checksum");
            require(pe.getInt(optional + 92) >= 5, "missing data directories");
            int directories = optional + 96;
            require(pe.getInt(directories + 32) == 0 && pe.getInt(directories + 36) == 0,
                    "signed launcher cannot be modified");
            int resourceRva = pe.getInt(directories + 16);
            int resourceSize = pe.getInt(directories + 20);
            int sectionTable = optional + u16(pe, header + 20);
            int resource = -1;
            for (int i = 0; i < u16(pe, header + 6); i++) {
                int section = sectionTable + 40 * i;
                int va = pe.getInt(section + 12);
                int rawSize = pe.getInt(section + 16);
                long delta = (long) resourceRva - va;
                if (delta >= 0 && delta + resourceSize <= rawSize) {
                    resource = Math.toIntExact(pe.getInt(section + 20) + delta);
                    break;
                }
            }
            require(resource >= 0 && resourceSize > 0 && (long) resource + resourceSize <= result.length,
                    "invalid resource section");

            // The launcher ships one four-resolution icon group in a single language.
            int iconDir = child(pe, resource, resourceSize, 0, RT_ICON, true);
            int groupDir = child(pe, resource, resourceSize, 0, RT_GROUP_ICON, true);
            int groupName = onlyChild(pe, resource, resourceSize, groupDir, true);
            int groupLeaf = onlyChild(pe, resource, resourceSize, groupName, false);
            int group = dataOffset(pe, resource, resourceRva, resourceSize, groupLeaf);
            int groupSize = pe.getInt(resource + groupLeaf + 4);
            require(groupSize == 6 + 14 * 4 && u16(pe, group) == 0 && u16(pe, group + 2) == 1
                    && u16(pe, group + 4) == 4, "unexpected icon group");
            int seen = 0;
            for (int i = 0; i < 4; i++) {
                int entry = group + 6 + 14 * i;
                int size = Byte.toUnsignedInt(pe.get(entry));
                size = size == 0 ? 256 : size;
                int height = Byte.toUnsignedInt(pe.get(entry + 1));
                require(height == (size == 256 ? 0 : size), "non-square icon");
                String name = switch (size) {
                    case 24 -> "icon-title.png";
                    case 32 -> "icon.png";
                    case 48 -> "icon-title@2x.png";
                    case 256 -> "icon@8x.png";
                    default -> throw new IOException("Unsupported launcher icon size: " + size);
                };
                int flag = switch (size) {
                    case 24 -> 1;
                    case 32 -> 2;
                    case 48 -> 4;
                    default -> 8;
                };
                require((seen & flag) == 0, "duplicate icon resolution");
                seen |= flag;
                int iconName = child(pe, resource, resourceSize, iconDir, u16(pe, entry + 12), true);
                int iconLeaf = onlyChild(pe, resource, resourceSize, iconName, false);
                int offset = dataOffset(pe, resource, resourceRva, resourceSize, iconLeaf);
                int capacity = pe.getInt(resource + iconLeaf + 4);
                require(capacity == pe.getInt(entry + 8), "inconsistent icon size");
                Path png = images.resolve(name);
                @Nullable BufferedImage decoded = ImageIO.read(png.toFile());
                if (decoded == null)
                    throw new IOException("Invalid icon asset " + name);
                require(decoded.getWidth() == size && decoded.getHeight() == size, "invalid icon dimensions " + name);

                // Preserve the existing icon encoding: DIB for small sizes, PNG for 256px.
                byte[] replacement;
                if (size == 256) {
                    require(pe.getInt(offset) == 0x474e5089, "expected PNG icon");
                    replacement = Files.readAllBytes(png);
                } else {
                    replacement = dib(pe, offset, capacity, decoded);
                }
                require(replacement.length <= capacity, "icon does not fit existing resource");
                System.arraycopy(replacement, 0, result, offset, replacement.length);
                Arrays.fill(result, offset + replacement.length, offset + capacity, (byte) 0);
                pe.putInt(resource + iconLeaf + 4, replacement.length);
                pe.putInt(entry + 8, replacement.length);
            }
            require(seen == 15, "missing icon resolution");
            return result;
        } catch (IndexOutOfBoundsException | ArithmeticException e) {
            throw new IOException("Invalid upstream Windows launcher resource table", e);
        }
    }

    /// Reads an unsigned little-endian 16-bit field.
    private static int u16(ByteBuffer data, int offset) {
        return Short.toUnsignedInt(data.getShort(offset));
    }

    /// Checks the expected PE layout without attempting to repair malformed binaries.
    private static void require(boolean condition, String detail) throws IOException {
        if (!condition)
            throw new IOException("Cannot brand Windows launcher: " + detail);
    }

    /// Checks a relative resource-section byte range before reading it.
    private static void range(int offset, int length, int size) throws IOException {
        require(offset >= 0 && length >= 0 && (long) offset + length <= size, "resource entry outside section");
    }

    /// Looks up a numeric resource directory entry, distinguishing subdirectories from data leaves.
    private static int child(ByteBuffer pe, int base, int size, int dir, int id, boolean directory) throws IOException {
        range(dir, 16, size);
        int start = base + dir;
        int count = u16(pe, start + 12) + u16(pe, start + 14);
        range(dir + 16, count * 8, size);
        for (int i = 0; i < count; i++) {
            int entry = start + 16 + 8 * i;
            if (pe.getInt(entry) == id) {
                int target = pe.getInt(entry + 4);
                require((target < 0) == directory, "unexpected resource directory level");
                return target & Integer.MAX_VALUE;
            }
        }
        throw new IOException("Missing Windows launcher icon resource " + id);
    }

    /// Reads a sole resource child, used for the group name and language directory.
    private static int onlyChild(ByteBuffer pe, int base, int size, int dir, boolean directory) throws IOException {
        range(dir, 24, size);
        int start = base + dir;
        require(u16(pe, start + 12) == 0 && u16(pe, start + 14) == 1, "expected one numeric resource child");
        return child(pe, base, size, dir, pe.getInt(start + 16), directory);
    }

    /// Converts a resource data-entry RVA to a file offset, validating its payload range.
    private static int dataOffset(ByteBuffer pe, int base, int resourceRva, int size, int leaf) throws IOException {
        range(leaf, 16, size);
        int relative = Math.subtractExact(pe.getInt(base + leaf), resourceRva);
        range(relative, pe.getInt(base + leaf + 4), size);
        return base + relative;
    }

    /// Encodes a 32-bit Windows icon bitmap and its aligned transparency mask.
    private static byte[] dib(ByteBuffer pe, int offset, int capacity, BufferedImage image) throws IOException {
        int size = image.getWidth();
        int maskStride = (size + 31) / 32 * 4;
        require(capacity == 40 + size * size * 4 + maskStride * size
                && pe.getInt(offset) == 40 && pe.getInt(offset + 4) == size
                && pe.getInt(offset + 8) == size * 2 && u16(pe, offset + 12) == 1
                && u16(pe, offset + 14) == 32 && pe.getInt(offset + 16) == 0, "unexpected 32-bit icon bitmap");
        byte[] result = new byte[capacity];
        pe.get(offset, result, 0, 40);
        ByteBuffer dib = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
        int mask = 40 + size * size * 4;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int pixel = image.getRGB(x, size - 1 - y);
                dib.putInt(40 + (y * size + x) * 4, pixel);
                if ((pixel >>> 24) == 0)
                    result[mask + y * maskStride + x / 8] |= (byte) (0x80 >>> (x % 8));
            }
        }
        return result;
    }
}
