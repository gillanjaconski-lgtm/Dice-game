package com.besson.dice_game.net;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import java.util.regex.Pattern;

/** Shared, Minecraft-independent wire validation and lossless pagination. */
public final class TargetPayloadLimits {
    public static final int MAX_ROWS = 32;
    public static final int MAX_ENTRIES_UNITS = 8192;
    public static final int MAX_ENTRIES_BYTES = 16384;
    public static final int MAX_PACKET_BYTES = 24576;
    public static final int MAX_LINE_UNITS = 1024;
    public static final int MAX_LINE_BYTES = 4096;
    public static final int MAX_TEXT_UNITS = 128;
    public static final int MAX_TEXT_BYTES = 512;
    public static final int MAX_RESOURCE_CHARS = 256;
    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern NUMBER = Pattern.compile("-?[0-9]+");

    private TargetPayloadLimits() { }

    /** Display-only cleaning; never use on source, UUID, numeric or resource fields. */
    public static String display(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < raw.length();) {
            int cp = raw.codePointAt(offset);
            offset += Character.charCount(cp);
            if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) {
                cp = 0xfffd;
            }
            if (cp == '|' || Character.isISOControl(cp) || cp == 0x2028 || cp == 0x2029) {
                cp = ' ';
            }
            int units = Character.charCount(cp);
            int width = cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
            if (out.length() + units > MAX_TEXT_UNITS || bytes + width > MAX_TEXT_BYTES) {
                break;
            }
            out.appendCodePoint(cp);
            bytes += width;
        }
        return out.toString();
    }

    public static int utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    public static void checkString(String value, int maxUnits, int maxBytes, String field) {
        Objects.requireNonNull(value, field);
        require(value.length() <= maxUnits, field + " exceeds UTF-16 budget");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                require(i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1)),
                        field + " contains malformed Unicode");
                i++;
            } else {
                require(!Character.isLowSurrogate(c), field + " contains malformed Unicode");
            }
        }
        require(utf8Length(value) <= maxBytes, field + " exceeds UTF-8 budget");
    }

    public static void checkText(String value, String field) {
        checkString(value, MAX_TEXT_UNITS, MAX_TEXT_BYTES, field);
        value.codePoints().forEach(cp -> require(cp != '|' && !Character.isISOControl(cp)
                && cp != 0x2028 && cp != 0x2029, field + " contains a delimiter/control"));
    }

    /** Structural identifiers are checked, never shortened or cleaned. */
    public static void checkSource(String value) {
        checkText(value, "source");
    }

    public static void checkResource(String value, String field) {
        require(value != null && value.length() <= MAX_RESOURCE_CHARS
                && RESOURCE.matcher(value).matches(), "Invalid " + field);
    }

    public static String decodeUtf8(byte[] bytes, int maxUnits, int maxBytes, String field) {
        require(bytes.length <= maxBytes, field + " exceeds UTF-8 budget");
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            checkString(value, maxUnits, maxBytes, field);
            return value;
        } catch (CharacterCodingException ex) {
            throw new IllegalArgumentException("Invalid UTF-8 in " + field, ex);
        }
    }

    public static int varIntBytes(int value) {
        int size = 1;
        while ((value & ~0x7f) != 0) {
            value >>>= 7;
            size++;
        }
        return size;
    }

    public static int varLongBytes(long value) {
        int size = 1;
        while ((value & ~0x7fL) != 0) {
            value >>>= 7;
            size++;
        }
        return size;
    }

    public static int stringBytes(String value) {
        int length = utf8Length(value);
        return varIntBytes(length) + length;
    }

    /** Header excludes entries (including its prefix). Includes the custom payload type ID. */
    public static int envelopeBytes(int id, String title, int view, int meta, String source,
            int simulationDistance, long snapshotId, int pageIndex, int scope) {
        return stringBytes("dice_game:target_prompt") + varIntBytes(id) + stringBytes(title)
                + varIntBytes(view) + varIntBytes(meta) + stringBytes(source)
                + varIntBytes(simulationDistance) + varLongBytes(snapshotId) + varIntBytes(pageIndex)
                + 1 + varIntBytes(scope) + 2;
    }

    public static void checkEntries(String entries, boolean options) {
        checkString(entries, MAX_ENTRIES_UNITS, MAX_ENTRIES_BYTES, "entries");
        if (entries.isEmpty()) {
            require(!options, "Options cannot be empty");
            return;
        }
        String[] rows = entries.split("\n", -1);
        require(rows.length <= MAX_ROWS, "Too many rows");
        for (int i = 0; i < rows.length; i++) {
            checkRow(rows[i], options, i);
        }
    }

    public static void checkRow(String row, boolean options, int optionIndex) {
        checkString(row, MAX_LINE_UNITS, MAX_LINE_BYTES, "entry");
        require(row.indexOf('\n') < 0 && row.indexOf('\r') < 0, "Entry contains newline");
        String[] fields = row.split("\\|", -1);
        require(fields.length == (options ? 3 : 15), "Invalid entry field count");
        long entityId = number(fields[0], Integer.MIN_VALUE, Integer.MAX_VALUE, "entityId");
        checkText(fields[1], "name");
        checkText(fields[2], "detail");
        if (options) {
            require(entityId == -1000L - optionIndex, "Invalid option index");
            return;
        }
        require(entityId >= 0, "Negative entity hint");
        number(fields[3], 0, Integer.MAX_VALUE, "health");
        number(fields[4], 1, Integer.MAX_VALUE, "maxHealth");
        number(fields[5], 0, Integer.MAX_VALUE, "attack");
        number(fields[6], 0, Integer.MAX_VALUE, "defense");
        checkResource(fields[7], "dimension");
        number(fields[8], 0, 1, "bounty");
        checkResource(fields[9], "entity type");
        UUID uuid = UUID.fromString(fields[10]);
        require(uuid.toString().equalsIgnoreCase(fields[10]), "Noncanonical UUID");
        number(fields[11], -1, Long.MAX_VALUE, "distance");
        number(fields[12], Long.MIN_VALUE, Long.MAX_VALUE, "x");
        number(fields[13], Long.MIN_VALUE, Long.MAX_VALUE, "z");
        number(fields[14], 0, Integer.MAX_VALUE, "marks");
    }

    private static long number(String raw, long min, long max, String field) {
        require(NUMBER.matcher(raw).matches(), "Invalid " + field);
        long value = Long.parseLong(raw);
        require(value >= min && value <= max, "Out of range " + field);
        return value;
    }

    /** Validate every row before returning any pages; failures cannot leak a partial complete snapshot. */
    public static List<String> paginateEntities(List<String> rows, IntUnaryOperator envelopeBytes) {
        for (String row : rows) {
            checkRow(row, false, 0);
        }
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        int count = 0;
        for (String row : rows) {
            String candidate = page.isEmpty() ? row : page + "\n" + row;
            if (count == MAX_ROWS || !fits(candidate, envelopeBytes.applyAsInt(pages.size()))) {
                require(!page.isEmpty(), "Single entry exceeds packet budget");
                pages.add(page.toString());
                page.setLength(0);
                count = 0;
            }
            if (!page.isEmpty()) {
                page.append('\n');
            }
            page.append(row);
            require(fits(page.toString(), envelopeBytes.applyAsInt(pages.size())), "Entry exceeds packet budget");
            count++;
        }
        if (!page.isEmpty() || pages.isEmpty()) {
            require(fits(page.toString(), envelopeBytes.applyAsInt(pages.size())), "Envelope exceeds budget");
            pages.add(page.toString());
        }
        return List.copyOf(pages);
    }

    private static boolean fits(String entries, int envelopeBytes) {
        int bytes = utf8Length(entries);
        return entries.length() <= MAX_ENTRIES_UNITS && bytes <= MAX_ENTRIES_BYTES
                && (long) envelopeBytes + varIntBytes(bytes) + bytes <= MAX_PACKET_BYTES;
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
