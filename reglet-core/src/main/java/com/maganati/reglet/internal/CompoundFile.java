package com.maganati.reglet.internal;

import com.maganati.reglet.DocumentValidationException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A minimal reader and writer for the Compound File Binary format (MS-CFB), as far as DOCX agile encryption needs it
 * (OF-E01: the two streams {@code EncryptionInfo} and {@code EncryptedPackage}) and the DOC reader its streams. Version 3 (512-byte sectors), the
 * FAT, the mini stream for small streams and DIFAT sectors for large files. Sector ids are unsigned 32-bit values held
 * in {@code long}. Internal API.
 */
public final class CompoundFile {
    /** The 8-byte signature of every compound file. */
    public static final byte[] SIGNATURE = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1 };

    private static final int SECTOR_SIZE = 512;
    private static final int MINI_SECTOR_SIZE = 64;
    private static final int MINI_STREAM_CUTOFF = 4096;
    private static final int MAX_REGION_ENTRIES = 109;
    private static final long FREE_SECTOR = 0xFFFFFFFFL;
    private static final long END_OF_CHAIN = 0xFFFFFFFEL;
    private static final long FAT_SECTOR = 0xFFFFFFFDL;
    private static final long DIFAT_SECTOR = 0xFFFFFFFCL;
    private static final int DIRECTORY_ENTRY_SIZE = 128;
    private static final String MINI = "\u0001mini";

    private CompoundFile() {}

    /** A named stream of a compound file. */
    public record Stream(String name, byte[] data) {}

    private record ChainStart(int start, long length) {}

    /** Whether the data starts with the compound-file signature. */
    public static boolean isCompoundFile(byte[] data) {
        return data.length >= SIGNATURE.length && Arrays.equals(data, 0, SIGNATURE.length, SIGNATURE, 0, SIGNATURE.length);
    }

    /** Writes a compound file with the given streams. A stream smaller than 4096 bytes goes into the mini stream. */
    public static void write(List<Stream> streams, OutputStream output) throws IOException {
        Objects.requireNonNull(streams, "streams");
        Objects.requireNonNull(output, "output");
        if (streams.size() > 64) {
            throw new DocumentValidationException("At most 64 streams are supported in a compound file.");
        }

        // 1. The mini stream: all small streams one after the other, in 64-byte mini sectors.
        ByteArrayOutputStream miniStream = new ByteArrayOutputStream();
        List<Long> miniFat = new ArrayList<>();
        Map<String, Integer> miniStart = new HashMap<>();
        for (Stream stream : streams) {
            byte[] data = stream.data();
            if (data.length >= MINI_STREAM_CUTOFF) {
                continue;
            }

            miniStart.put(stream.name(), miniFat.size());
            int sectors = (data.length + MINI_SECTOR_SIZE - 1) / MINI_SECTOR_SIZE;
            for (int index = 0; index < Math.max(1, sectors); index++) {
                int offset = index * MINI_SECTOR_SIZE;
                byte[] chunk = new byte[MINI_SECTOR_SIZE];
                int count = data.length == 0 ? 0 : Math.min(MINI_SECTOR_SIZE, data.length - offset);
                if (count > 0) {
                    System.arraycopy(data, offset, chunk, 0, count);
                }

                miniStream.write(chunk);
                miniFat.add(index == Math.max(1, sectors) - 1 ? END_OF_CHAIN : (long) miniFat.size() + 1);
            }
        }

        int miniFatSectors = (miniFat.size() * 4 + SECTOR_SIZE - 1) / SECTOR_SIZE;

        // 2. Regular streams: the mini stream container and every large stream, sector by sector.
        List<byte[]> regular = new ArrayList<>();
        Map<String, ChainStart> chains = new HashMap<>();
        int nextSector = 0;
        byte[] mini = miniStream.toByteArray();
        if (mini.length > 0) {
            List<byte[]> sectors = split(mini);
            chains.put(MINI, new ChainStart(nextSector, mini.length));
            nextSector += sectors.size();
            regular.addAll(sectors);
        }

        for (Stream stream : streams) {
            if (stream.data().length < MINI_STREAM_CUTOFF) {
                continue;
            }

            List<byte[]> sectors = split(stream.data());
            chains.put(stream.name(), new ChainStart(nextSector, stream.data().length));
            nextSector += sectors.size();
            regular.addAll(sectors);
        }

        int miniFatStart = nextSector;
        nextSector += miniFatSectors;

        // 3. The directory: the root entry and one entry per stream.
        int directoryEntries = streams.size() + 1;
        int directorySectors = (directoryEntries * DIRECTORY_ENTRY_SIZE + SECTOR_SIZE - 1) / SECTOR_SIZE;
        int directoryStart = nextSector;
        nextSector += directorySectors;

        int dataSectors = nextSector;

        // 4. The FAT covers the data sectors, itself and the DIFAT sectors.
        int[] fit = fitFat(dataSectors);
        int fatSectors = fit[0];
        int difatSectors = fit[1];
        long[] fat = new long[fatSectors * (SECTOR_SIZE / 4)];
        Arrays.fill(fat, FREE_SECTOR);

        if (miniFatSectors > 0) {
            chain(fat, miniFatStart, miniFatSectors);
        }

        chain(fat, directoryStart, directorySectors);
        if (mini.length > 0) {
            chain(fat, chains.get(MINI).start(), (mini.length + SECTOR_SIZE - 1) / SECTOR_SIZE);
        }

        for (Stream stream : streams) {
            if (stream.data().length >= MINI_STREAM_CUTOFF) {
                chain(fat, chains.get(stream.name()).start(), (stream.data().length + SECTOR_SIZE - 1) / SECTOR_SIZE);
            }
        }

        for (int index = 0; index < fatSectors; index++) {
            fat[dataSectors + index] = FAT_SECTOR;
        }

        for (int index = 0; index < difatSectors; index++) {
            fat[dataSectors + fatSectors + index] = DIFAT_SECTOR;
        }

        // 5. Write the header.
        byte[] header = new byte[SECTOR_SIZE];
        System.arraycopy(SIGNATURE, 0, header, 0, SIGNATURE.length);
        writeUInt16(header, 24, 0x003E);           // minor version
        writeUInt16(header, 26, 0x0003);           // major version 3
        writeUInt16(header, 28, 0xFFFE);           // byte order
        writeUInt16(header, 30, 9);                // sector shift (512 bytes)
        writeUInt16(header, 32, 6);                // mini sector shift (64 bytes)
        writeUInt32(header, 40, 0);                // directory sectors (0 for version 3)
        writeUInt32(header, 44, fatSectors);
        writeUInt32(header, 48, directoryStart);
        writeUInt32(header, 52, 0);                // transaction signature
        writeUInt32(header, 56, MINI_STREAM_CUTOFF);
        writeUInt32(header, 60, miniFatSectors > 0 ? miniFatStart : END_OF_CHAIN);
        writeUInt32(header, 64, miniFatSectors);
        writeUInt32(header, 68, difatSectors > 0 ? dataSectors + fatSectors : END_OF_CHAIN);
        writeUInt32(header, 72, difatSectors);

        // The DIFAT array of the header: the first FAT sector ids (at most 109).
        int headerDifat = headerDifatCapacity(fatSectors, difatSectors);
        for (int index = 0; index < MAX_REGION_ENTRIES; index++) {
            writeUInt32(header, 76 + (index * 4), index < headerDifat ? dataSectors + index : FREE_SECTOR);
        }

        output.write(header);

        // 6. The data sectors.
        for (byte[] sector : regular) {
            output.write(sector);
        }

        // 7. The mini FAT.
        byte[] miniFatBytes = new byte[miniFatSectors * SECTOR_SIZE];
        for (int index = 0; index < miniFat.size(); index++) {
            writeUInt32(miniFatBytes, index * 4, miniFat.get(index));
        }
        output.write(miniFatBytes);

        // 8. The directory.
        byte[] directory = new byte[directorySectors * SECTOR_SIZE];
        writeDirectoryEntry(directory, 0, "Root Entry", (byte) 5, streams.isEmpty() ? -1 : 1, -1, -1,
                mini.length > 0 ? chains.get(MINI).start() : END_OF_CHAIN, mini.length);
        for (int index = 0; index < streams.size(); index++) {
            Stream stream = streams.get(index);
            int entry = index + 1;
            long start = stream.data().length < MINI_STREAM_CUTOFF ? miniStart.get(stream.name()) : chains.get(stream.name()).start();
            writeDirectoryEntry(directory, entry, stream.name(), (byte) 2, -1, index + 1 < streams.size() ? entry + 1 : -1, -1,
                    stream.data().length == 0 ? END_OF_CHAIN : start, stream.data().length);
        }
        output.write(directory);

        // 9. The FAT and the DIFAT sectors that do not fit into the header.
        byte[] fatBytes = new byte[fatSectors * SECTOR_SIZE];
        for (int index = 0; index < fat.length; index++) {
            writeUInt32(fatBytes, index * 4, fat[index]);
        }
        output.write(fatBytes);

        int extra = fatSectors - headerDifatCapacity(fatSectors, difatSectors);
        if (difatSectors > 0) {
            byte[] difatBytes = new byte[difatSectors * SECTOR_SIZE];
            int perSector = SECTOR_SIZE / 4 - 1;
            for (int index = 0; index < extra; index++) {
                int sector = index / perSector;
                int slot = index % perSector;
                writeUInt32(difatBytes, (sector * SECTOR_SIZE) + (slot * 4), dataSectors + headerDifatCapacity(fatSectors, difatSectors) + index);
            }

            for (int sector = 0; sector < difatSectors; sector++) {
                long next = sector + 1 < difatSectors ? dataSectors + fatSectors + sector + 1 : END_OF_CHAIN;
                writeUInt32(difatBytes, (sector * SECTOR_SIZE) + (SECTOR_SIZE - 4), next);
            }
            output.write(difatBytes);
        }

        output.flush();
    }

    private static void chain(long[] fat, int start, int sectors) {
        for (int index = 0; index < sectors; index++) {
            fat[start + index] = index == sectors - 1 ? END_OF_CHAIN : start + index + 1;
        }
    }

    /** Reads a stream of a compound file by name; null when the stream does not exist. */
    public static byte[] read(byte[] data, String name) {
        Objects.requireNonNull(name, "name");
        if (!isCompoundFile(data) || data.length < SECTOR_SIZE) {
            throw new DocumentValidationException("The compound file is too short.");
        }

        if (readUInt16(data, 30) != 9) {
            throw new DocumentValidationException("Compound files with sectors other than 512 bytes (version 4) are not read.");
        }

        long fatSectors = readUInt32(data, 44);
        long directoryStart = readUInt32(data, 48);
        long miniFatStart = readUInt32(data, 60);
        long miniFatSectors = readUInt32(data, 64);
        long difatStart = readUInt32(data, 68);
        long difatSectors = readUInt32(data, 72);

        // Every count and size in the header and the directory comes from the file: none may exceed what the file holds.
        int fileSectors = (data.length / SECTOR_SIZE) - 1;
        if (fatSectors > fileSectors || miniFatSectors > fileSectors || difatSectors > fileSectors) {
            throw new DocumentValidationException("The compound file header is invalid.");
        }

        // The FAT sector ids: the header's DIFAT array and the DIFAT sectors.
        List<Long> fatIds = new ArrayList<>((int) fatSectors);
        for (int index = 0; index < MAX_REGION_ENTRIES && fatIds.size() < fatSectors; index++) {
            long id = readUInt32(data, 76 + (index * 4));
            if (id != FREE_SECTOR) {
                fatIds.add(id);
            }
        }

        long difat = difatStart;
        for (int index = 0; index < difatSectors && difat != END_OF_CHAIN && difat != FREE_SECTOR; index++) {
            byte[] sector = sector(data, difat);
            for (int slot = 0; slot < (SECTOR_SIZE / 4) - 1 && fatIds.size() < fatSectors; slot++) {
                long id = readUInt32(sector, slot * 4);
                if (id != FREE_SECTOR) {
                    fatIds.add(id);
                }
            }
            difat = readUInt32(sector, SECTOR_SIZE - 4);
        }

        List<Long> fat = new ArrayList<>(fatIds.size() * (SECTOR_SIZE / 4));
        for (long id : fatIds) {
            byte[] sector = sector(data, id);
            for (int slot = 0; slot < SECTOR_SIZE / 4; slot++) {
                fat.add(readUInt32(sector, slot * 4));
            }
        }

        byte[] directory = chain(data, fat, directoryStart, -1);
        int entry = find(directory, name);
        if (entry < 0) {
            return null;
        }

        long size = readUInt32(directory, (entry * DIRECTORY_ENTRY_SIZE) + 120);
        long start = readUInt32(directory, (entry * DIRECTORY_ENTRY_SIZE) + 116);
        if (size == 0) {
            return new byte[0];
        }

        if (size > data.length) {
            throw new DocumentValidationException("A compound file stream is larger than the file.");
        }

        if (size < MINI_STREAM_CUTOFF) {
            long rootStart = readUInt32(directory, 116);
            long rootSize = readUInt32(directory, 120);
            if (rootSize > data.length) {
                throw new DocumentValidationException("The mini stream is larger than the compound file.");
            }
            byte[] miniStream = chain(data, fat, rootStart, (int) rootSize);
            byte[] miniFatBytes = miniFatSectors > 0 ? chain(data, fat, miniFatStart, (int) miniFatSectors * SECTOR_SIZE) : new byte[0];
            List<Long> miniFat = new ArrayList<>(miniFatBytes.length / 4);
            for (int index = 0; index + 4 <= miniFatBytes.length; index += 4) {
                miniFat.add(readUInt32(miniFatBytes, index));
            }

            byte[] result = new byte[(int) size];
            int written = 0;
            long miniSector = start;
            int guard = 0;
            boolean fits = true;
            while (miniSector != END_OF_CHAIN && miniSector != FREE_SECTOR && written < result.length && guard++ < 1_000_000) {
                long offset = miniSector * MINI_SECTOR_SIZE;
                int count = Math.min(MINI_SECTOR_SIZE, result.length - written);
                if (offset + count > miniStream.length) {
                    fits = false;
                    break;
                }

                System.arraycopy(miniStream, (int) offset, result, written, count);
                written += count;
                miniSector = miniSector < miniFat.size() ? miniFat.get((int) miniSector) : END_OF_CHAIN;
            }

            if (fits && written == result.length) {
                return result;
            }

            // Some producers (olefile-based writers) place a small stream in the regular sectors although the format
            // says it belongs to the mini stream; the FAT chain is then the only possible reading.
            byte[] fallback = chain(data, fat, start, (int) size);
            if (fallback.length == size) {
                return fallback;
            }
            throw new DocumentValidationException("The mini stream of the compound file is truncated.");
        }

        return chain(data, fat, start, (int) size);
    }

    /** The number of FAT sectors and of DIFAT sectors needed so that they cover the data sectors plus themselves. */
    private static int[] fitFat(int sectors) {
        int perSector = SECTOR_SIZE / 4;
        for (int fat = 1; fat < 1_000_000; fat++) {
            int difat = fat <= MAX_REGION_ENTRIES ? 0 : (fat - MAX_REGION_ENTRIES + perSector - 2) / (perSector - 1);
            if ((long) fat * perSector >= (long) sectors + fat + difat) {
                return new int[] { fat, difat };
            }
        }
        throw new DocumentValidationException("The compound file would be too large.");
    }

    /** How many FAT sector ids fit into the header's DIFAT array. */
    private static int headerDifatCapacity(int fatSectors, int difatSectors) {
        return difatSectors == 0 ? fatSectors : MAX_REGION_ENTRIES;
    }

    private static List<byte[]> split(byte[] data) {
        int count = (data.length + SECTOR_SIZE - 1) / SECTOR_SIZE;
        List<byte[]> sectors = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            byte[] sector = new byte[SECTOR_SIZE];
            int offset = index * SECTOR_SIZE;
            System.arraycopy(data, offset, sector, 0, Math.min(SECTOR_SIZE, data.length - offset));
            sectors.add(sector);
        }
        return sectors;
    }

    /** Follows a FAT chain and returns the bytes of the chain. */
    private static byte[] chain(byte[] data, List<Long> fat, long start, int size) {
        ByteArrayOutputStream result = new ByteArrayOutputStream(Math.max(size, 0));
        long sector = start;
        int guard = 0;
        while (sector != END_OF_CHAIN && sector != FREE_SECTOR) {
            // A chain cannot have more sectors than the file: a longer one loops.
            if (guard++ > data.length / SECTOR_SIZE) {
                throw new DocumentValidationException("A sector chain of the compound file loops.");
            }

            if (sector >= fat.size()) {
                throw new DocumentValidationException("The compound file references a sector outside its FAT.");
            }

            result.writeBytes(sector(data, sector));
            if (size >= 0 && result.size() >= size) {
                break;
            }
            sector = fat.get((int) sector);
        }

        byte[] bytes = result.toByteArray();
        return size >= 0 && bytes.length > size ? Arrays.copyOf(bytes, size) : bytes;
    }

    private static byte[] sector(byte[] data, long index) {
        long offset = SECTOR_SIZE + (index * SECTOR_SIZE);
        if (offset < 0 || offset + SECTOR_SIZE > data.length) {
            throw new DocumentValidationException("The compound file is truncated.");
        }
        return Arrays.copyOfRange(data, (int) offset, (int) offset + SECTOR_SIZE);
    }

    private static void writeDirectoryEntry(byte[] directory, int index, String name, byte type, int child, int right, int left, long start, long size) {
        int offset = index * DIRECTORY_ENTRY_SIZE;
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(nameBytes, 0, directory, offset, Math.min(nameBytes.length, 62));
        writeUInt16(directory, offset + 64, nameBytes.length + 2);
        directory[offset + 66] = type;
        directory[offset + 67] = 1;                 // black
        writeUInt32(directory, offset + 68, left);
        writeUInt32(directory, offset + 72, right);
        writeUInt32(directory, offset + 76, child);
        writeUInt32(directory, offset + 116, start);
        writeUInt32(directory, offset + 120, Math.min(size, 0xFFFFFFFFL));
        writeUInt32(directory, offset + 124, size >>> 32);
    }

    /**
     * The stream of that name among the root storage's children: their tree is walked from the root's child, each entry
     * once, so a stream of an embedded object (inside a storage) is never taken for the document's own.
     */
    private static int find(byte[] directory, String name) {
        int count = directory.length / DIRECTORY_ENTRY_SIZE;
        Deque<Integer> pending = new ArrayDeque<>();
        Set<Integer> seen = new HashSet<>();
        pending.push(count > 0 ? (int) readUInt32(directory, 76) : -1);
        while (!pending.isEmpty()) {
            int index = pending.pop();
            if (index <= 0 || index >= count || !seen.add(index)) {
                continue;
            }
            int offset = index * DIRECTORY_ENTRY_SIZE;
            if (directory[offset + 66] == 2 && readName(directory, index).equalsIgnoreCase(name)) {
                return index;
            }
            pending.push((int) readUInt32(directory, offset + 68));
            pending.push((int) readUInt32(directory, offset + 72));
        }
        return -1;
    }

    private static String readName(byte[] directory, int index) {
        int offset = index * DIRECTORY_ENTRY_SIZE;
        int length = readUInt16(directory, offset + 64);
        if (length < 2 || length > 64) {
            return "";
        }
        return new String(directory, offset, length - 2, StandardCharsets.UTF_16LE);
    }

    public static void writeUInt16(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
    }

    public static void writeUInt32(byte[] target, int offset, long value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }

    public static int readUInt16(byte[] source, int offset) {
        return (source[offset] & 0xFF) | ((source[offset + 1] & 0xFF) << 8);
    }

    public static long readUInt32(byte[] source, int offset) {
        return (source[offset] & 0xFFL) | ((source[offset + 1] & 0xFFL) << 8) | ((source[offset + 2] & 0xFFL) << 16) | ((source[offset + 3] & 0xFFL) << 24);
    }
}
