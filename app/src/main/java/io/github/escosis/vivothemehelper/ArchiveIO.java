package io.github.escosis.vivothemehelper;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Outer-ITZ reading and construction. Deliberately thin: the host's own parser is the authority, and the
 * module only needs the manifest ids, the entry list and the key class to decide whether it may rewrite ids.
 */
final class ArchiveIO {
    static final int MAX_KEY_CLASSIFY_BYTES = 16 * 1024;
    private static final int COPY_BUFFER = 32 * 1024;
    private static final Pattern ENCODING = Pattern.compile(
            "(?i)<\\?xml\\s+[^?]*encoding\\s*=\\s*['\"]([^'\"]+)['\"]");

    private ArchiveIO() {}

    interface Checkpoint { void check() throws IOException; }

    /** Cancellation only: the module imposes no processing deadline. */
    static final class Deadline implements Checkpoint {
        private final Thread owner;

        Deadline() { owner = Thread.currentThread(); }

        boolean cancelled() { return owner.isInterrupted(); }

        @Override public void check() throws IOException {
            if (cancelled()) throw new InterruptedIOException("导入已取消");
        }
    }

    enum Kind { ZIP, TTF, VIVO_FONT, OTF, MP4, OTHER }
    private static final byte[] VIVO_FONT_TRAILER = "VivoSettings".getBytes(StandardCharsets.US_ASCII);
    private static final long MAX_BMFF_HEADER_PREFIX = 1024L * 1024;

    static Kind sniff(File file) throws IOException {
        byte[] b = new byte[16];
        int length = 0;
        int stalled = 0;
        try (FileInputStream in = new FileInputStream(file)) {
            while (length < b.length) {
                int count = in.read(b, length, b.length - length);
                if (count < 0) break;
                if (count == 0) { if (++stalled > 16) throw new IOException("文件头读取没有进展"); continue; }
                stalled = 0;
                length += count;
            }
        }
        if (length >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) return Kind.ZIP;
        if (length >= 4 && ((b[0] == 0 && b[1] == 1 && b[2] == 0 && b[3] == 0)
                || (b[0] == 't' && b[1] == 'r' && b[2] == 'u' && b[3] == 'e'))) return Kind.TTF;
        if (length >= 4 && b[0] == 'O' && b[1] == 'T' && b[2] == 'T' && b[3] == 'O') return Kind.OTF;
        if (length >= 8 && hasBmffHeader(file)) return Kind.MP4;
        if (hasVivoFontTrailer(file)) return Kind.VIVO_FONT;
        return Kind.OTHER;
    }

    /** Same exact twelve-byte marker read by host ApplyThemeUtils, but read-only. */
    static boolean hasVivoFontTrailer(File file) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            if (input.length() < VIVO_FONT_TRAILER.length) return false;
            byte[] trailer = new byte[VIVO_FONT_TRAILER.length];
            input.seek(input.length() - trailer.length);
            input.readFully(trailer);
            return Arrays.equals(trailer, VIVO_FONT_TRAILER);
        }
    }

    private static boolean hasBmffHeader(File video) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(video, "r")) {
            long position = 0;
            for (int boxes = 0; boxes < 64 && position <= MAX_BMFF_HEADER_PREFIX; boxes++) {
                long[] box = bmffBox(file, position);
                if (box == null) return false;
                int type = (int) box[1];
                if (type == 0x66747970) return validFtyp(box);
                if (!bmffPrefixType(type) || (type == 0x75756964 && box[0] < box[2] + 16)) return false;
                position += box[0];
            }
            return false;
        }
    }

    private static boolean bmffPrefixType(int type) {
        return type == 0x66726565 || type == 0x736b6970 || type == 0x77696465 || type == 0x75756964;
    }

    private static boolean validFtyp(long[] box) {
        return box[0] >= box[2] + 8 && box[0] <= 4096 && ((box[0] - box[2] - 8) & 3) == 0;
    }

    private static long[] bmffBox(RandomAccessFile file, long position) throws IOException {
        long remaining = file.length() - position;
        if (position < 0 || remaining < 8) return null;
        file.seek(position);
        long size = file.readInt() & 0xffffffffL;
        long type = file.readInt() & 0xffffffffL;
        int header = 8;
        if (size == 1) {
            if (remaining < 16) return null;
            size = file.readLong();
            header = 16;
        } else if (size == 0) size = remaining;
        if (size < header || size > remaining) return null;
        return new long[]{size, type, header};
    }

    static long copy(InputStream input, OutputStream output, Checkpoint check) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER];
        long count = 0;
        int zeroReads = 0;
        for (;;) {
            check.check();
            int n = input.read(buffer);
            check.check();
            if (n < 0) break;
            if (n == 0) {
                if (++zeroReads > 32) throw new IOException("输入流没有继续提供数据");
                continue;
            }
            zeroReads = 0;
            output.write(buffer, 0, n);
            count += n;
        }
        return count;
    }

    static byte[] readAll(InputStream input, Checkpoint check) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        copy(input, bytes, check);
        return bytes.toByteArray();
    }

    static File createExclusive(File directory, String basename) throws IOException {
        File target = new File(directory, basename);
        if (!target.createNewFile()) throw new FileAlreadyExistsException(target.getAbsolutePath());
        return target;
    }

    static void writeExclusive(File target, byte[] bytes) throws IOException {
        if (!target.createNewFile()) throw new FileAlreadyExistsException(target.getAbsolutePath());
        boolean completed = false;
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(bytes);
            out.flush();
            out.getFD().sync();
            completed = true;
        } finally {
            if (!completed) Files.deleteIfExists(target.toPath());
        }
    }

    static void copyToOwnedFile(File source, File target, Checkpoint check) throws IOException {
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            copy(in, out, check);
            out.flush();
            out.getFD().sync();
        }
    }

    /** Same-directory rename; the destination must not exist yet. */
    static void publishAtomic(File part, File destination) throws IOException {
        if (!part.getParentFile().getCanonicalFile().equals(destination.getParentFile().getCanonicalFile()))
            throw new IOException("提交临时文件不在目标目录");
        if (!part.isFile() || part.length() == 0) throw new IOException("提交文件为空或已丢失");
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(destination.getAbsolutePath());
        Files.move(part.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE);
    }

    static String generatedItzName() { return "local_" + UUID.randomUUID().toString() + ".itz"; }

    static String wallpaperName(String packageId, String resId) throws IOException {
        // Mirrors w4.f.u(String,String) exactly, with bounded numeric IDs generated by us.
        requireNumericId(packageId);
        requireNumericId(resId);
        return packageId.equals(resId) ? resId + ".jpg" : packageId + "--" + resId + ".jpg";
    }

    static String title(String displayName) {
        String name = displayName == null ? "" : displayName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return cleanTitle(name);
    }

    private static String cleanTitle(String name) {
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < name.length() && safe.length() < 80; i++) {
            char c = name.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < name.length() && Character.isLowSurrogate(name.charAt(i + 1))
                        && safe.length() < 79) {
                    safe.append(c).append(name.charAt(++i));
                }
            } else if (!Character.isLowSurrogate(c) && c >= 0x20 && c != 0x7f
                    && c != 0xfffe && c != 0xffff && !(c >= 0x202a && c <= 0x202e)
                    && !(c >= 0x2066 && c <= 0x2069)) {
                safe.append(c);
            }
        }
        String result = safe.toString().trim();
        return result.isEmpty() ? "本地资源" : result;
    }

    static String xmlText(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    static String description(int type, String name, String packageId, String resId)
            throws IOException {
        if (type != 4 && type != 2) throw new IOException("仅 TTF 与 MP4 可在本地构造 ITZ");
        requireNumericId(packageId);
        requireNumericId(resId);
        String escaped = xmlText(name);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<theme>\n"
                + "<id>" + packageId + "</id><uid>" + resId + "</uid><id3>" + packageId + "</id3>\n"
                + "<titles><title locale=\"zh_CN\">" + escaped + "</title>"
                + "<title locale=\"en_US\">" + escaped + "</title></titles>\n"
                + "<authors><author locale=\"zh_CN\">本地文件</author></authors>\n"
                + "<designers><designer locale=\"zh_CN\"></designer></designers>\n"
                + "<descriptions><description locale=\"zh_CN\">用户选择的本地文件</description></descriptions>\n"
                + "<edition>1</edition>\n"
                + (type == 2 ? "<extra_packageType>mp4</extra_packageType>\n" : "")
                + "</theme>\n";
    }

    static void buildMediaItz(File destination, File media, int type, String name,
                              String packageId, String resId, Map<String, File> previews,
                              Checkpoint check) throws IOException {
        // ApplyThemeHelper flattens the .ttf entry and looks for ThemeItem.name + ".ttf".
        String label = type == 4 ? cleanTitle(name == null ? "" : name)
                .replaceAll("[\\\\/:*?\"<>|]|\\.{2,}|\\.$", "_").replace("wallpaper_second", "wallpaper-second")
                : title(name);
        String xml = description(type, label, packageId, resId);
        String core = type == 4 ? "fonts/" + label + ".ttf" : "livewallpaper/video_livewallpaper.mp4";
        if (media.length() == 0) throw new IOException("媒体文件为空");
        if (!destination.createNewFile()) throw new FileAlreadyExistsException(destination.getAbsolutePath());
        boolean done = false;
        try (FileOutputStream file = new FileOutputStream(destination);
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(file))) {
            zip.setLevel(6);
            putBytes(zip, "description.xml", xml.getBytes(StandardCharsets.UTF_8));
            putFile(zip, core, media, check);
            Set<String> names = new HashSet<>();
            names.add("description.xml");
            names.add(core);
            for (Map.Entry<String, File> preview : previews.entrySet()) {
                if (!names.add(preview.getKey())) throw new IOException("重复构包条目");
                putFile(zip, preview.getKey(), preview.getValue(), check);
            }
            zip.finish();
            zip.flush();
            file.getFD().sync();
            done = true;
        } finally {
            if (!done) Files.deleteIfExists(destination.toPath());
        }
    }

    private static void putBytes(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void putFile(ZipOutputStream zip, String name, File file, Checkpoint check)
            throws IOException {
        if (!file.isFile() || file.length() == 0) throw new IOException("构包输入为空");
        zip.putNextEntry(new ZipEntry(name));
        try (FileInputStream in = new FileInputStream(file)) {
            copy(in, zip, check);
        }
        zip.closeEntry();
    }

    enum KeyMaterial {
        ABSENT, ZERO_BYTES, BLANK, OTHER;

        boolean isKeyless() { return this != OTHER; }
    }

    /** Called after the key entry has been read; real content makes the package non-rewritable. */
    static KeyMaterial classifyRootKey(byte[] bytes) {
        if (bytes == null) return KeyMaterial.ABSENT;
        if (bytes.length == 0) return KeyMaterial.ZERO_BYTES;
        if (bytes.length > MAX_KEY_CLASSIFY_BYTES) return KeyMaterial.OTHER;
        final String text;
        try { text = utf8(bytes); }
        catch (IOException malformed) { return KeyMaterial.OTHER; }
        int begin = text.startsWith("\ufeff") ? 1 : 0;
        boolean whitespaceOnly = true;
        for (int i = begin; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!jsonSpace(c) && !Character.isSpaceChar(c)) { whitespaceOnly = false; break; }
        }
        if (whitespaceOnly) return KeyMaterial.BLANK;
        int end = text.length();
        while (begin < end && jsonSpace(text.charAt(begin))) begin++;
        while (end > begin && jsonSpace(text.charAt(end - 1))) end--;
        String value = text.substring(begin, end);
        if ("null".equals(value) || "\"\"".equals(value)) return KeyMaterial.BLANK;
        if (value.length() >= 2) {
            char first = value.charAt(0), last = value.charAt(value.length() - 1);
            if ((first == '{' && last == '}') || (first == '[' && last == ']')) {
                for (int i = 1; i < value.length() - 1; i++) {
                    if (!jsonSpace(value.charAt(i))) return KeyMaterial.OTHER;
                }
                return KeyMaterial.BLANK;
            }
        }
        return KeyMaterial.OTHER;
    }

    private static boolean jsonSpace(char value) {
        return value == ' ' || value == '\t' || value == '\n' || value == '\r';
    }

    static final class Manifest {
        final String xml;
        final String packageId;
        final String resId;
        final String oldId;
        final boolean keyless;
        final boolean simpleIds;
        final List<String> entries;
        final Map<String, Long> sizes;

        Manifest(String xml, XmlGuard guard, boolean keyless, Map<String, Long> sizes) {
            this.xml = xml;
            packageId = guard.values.get("id3");
            resId = guard.values.get("uid");
            oldId = guard.values.get("id");
            this.keyless = keyless;
            simpleIds = "theme".equals(guard.root) && guard.canRewrite;
            this.entries = Collections.unmodifiableList(new ArrayList<>(sizes.keySet()));
            this.sizes = Collections.unmodifiableMap(sizes);
        }

        boolean hasData(String name) {
            Long length = sizes.get(name);
            return length != null && length > 0 && !name.endsWith("/");
        }

        /** Only the manifest shape decides: the key entry is dropped on rewrite, so its presence is irrelevant. */
        boolean supportsRewrite(int type) { return simpleIds; }

        boolean has(String name) { return sizes.containsKey(name); }

        void requireFontApplyEntry(String label) throws IOException {
            if (label == null || label.isEmpty()) throw new IOException("字体缺少 vivo主题显示名");
            String filename = label + ".ttf";
            String match = null;
            for (String entry : entries) {
                if (!filename.equals(entry.substring(entry.lastIndexOf('/') + 1))) continue;
                if (match != null) throw new IOException("字体包有多个同名 .ttf，应用时无法区分");
                match = entry;
            }
            if (match == null || !hasData(match))
                throw new IOException("字体包缺少与 vivo主题显示名一致的非空 .ttf（区分大小写）");
        }
    }

    /** Enumerates the archive the same way the host does, without duplicating a ZIP parser. */
    static Manifest inspect(File archive, Checkpoint check) throws IOException {
        if (!archive.isFile()) throw new IOException("ITZ 不是可读文件");
        Map<String, Long> sizes = new LinkedHashMap<>();
        byte[] manifest = null;
        KeyMaterial key = KeyMaterial.ABSENT;
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                check.check();
                ZipEntry entry = all.nextElement();
                String name = entry.getName();
                if (!sizes.containsKey(name)) sizes.put(name, entry.isDirectory() ? 0L : entry.getSize());
                if ("description.xml".equals(name)) {
                    manifest = readAll(zip.getInputStream(entry), check);
                } else if ("key".equals(name)) {
                    key = entry.isDirectory() ? KeyMaterial.OTHER
                            : entry.getSize() > MAX_KEY_CLASSIFY_BYTES ? KeyMaterial.OTHER
                            : classifyRootKey(readAll(zip.getInputStream(entry), check));
                }
            }
        }
        if (manifest == null) throw new IOException("ITZ 缺少根 description.xml");
        String xml = utf8(manifest);
        return new Manifest(xml, parseXml(xml), key.isKeyless(), sizes);
    }

    static File extractOwned(File archive, String entryName, File destination, Checkpoint check)
            throws IOException {
        if (!destination.createNewFile()) throw new FileAlreadyExistsException(destination.getAbsolutePath());
        boolean done = false;
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null || entry.isDirectory()) throw new IOException("媒体条目缺失");
            try (InputStream in = zip.getInputStream(entry);
                 FileOutputStream out = new FileOutputStream(destination)) {
                copy(in, out, check);
                out.flush();
                out.getFD().sync();
            }
            done = true;
            return destination;
        } finally {
            if (!done) Files.deleteIfExists(destination.toPath());
        }
    }

    /** Rewrites the three id leaves, preserving every other entry byte for byte and dropping any key entry. */
    static Manifest rewriteIds(File source, File destination, Manifest before, int type,
                               String newPackage, String newResource, Checkpoint check) throws IOException {
        if (!before.supportsRewrite(type)) throw new IOException("该文件的清单格式不支持更改资源 ID。");
        requireNumericId(newPackage);
        requireNumericId(newResource);
        String xml = replaceId(before.xml, "id", newPackage);
        xml = replaceId(xml, "uid", newResource);
        xml = replaceId(xml, "id3", newPackage);
        byte[] rewrittenXml = xml.getBytes(StandardCharsets.UTF_8);
        XmlGuard rewritten = parseXml(xml);
        if (!newPackage.equals(rewritten.values.get("id3")) || !newResource.equals(rewritten.values.get("uid")))
            throw new IOException("修改 ID 后的清单校验失败");
        if (!destination.createNewFile()) throw new FileAlreadyExistsException(destination.getAbsolutePath());
        boolean done = false;
        try (ZipFile zip = new ZipFile(source);
             FileOutputStream file = new FileOutputStream(destination);
             ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(file))) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                check.check();
                ZipEntry original = entries.nextElement();
                // A stored key binds the old ids and digests; the rewritten copy is a new local resource, so it
                // is dropped instead of being carried over stale.
                if ("key".equals(original.getName())) continue;
                ZipEntry entry = new ZipEntry(original.getName());
                // Preserve STORED core entries (several host consumers expect that layout).
                if (original.getMethod() == ZipEntry.STORED && !"description.xml".equals(original.getName())) {
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(original.getSize());
                    entry.setCompressedSize(original.getSize());
                    entry.setCrc(original.getCrc());
                }
                if (original.getTime() >= 0) entry.setTime(original.getTime());
                out.putNextEntry(entry);
                if ("description.xml".equals(original.getName())) {
                    out.write(rewrittenXml);
                } else {
                    try (InputStream in = zip.getInputStream(original)) {
                        copy(in, out, check);
                    }
                }
                out.closeEntry();
            }
            out.finish();
            out.flush();
            file.getFD().sync();
            done = true;
        } finally {
            if (!done) Files.deleteIfExists(destination.toPath());
        }
        return inspect(destination, check);
    }

    private static String replaceId(String xml, String tag, String replacement) throws IOException {
        Pattern pattern = Pattern.compile("(?s)<" + tag + ">[^<]*</" + tag + ">");
        Matcher matcher = pattern.matcher(xml);
        if (!matcher.find()) throw new IOException("不支持该 ID 标签格式");
        String result = matcher.replaceFirst(Matcher.quoteReplacement("<" + tag + ">" + replacement + "</" + tag + ">"));
        if (matcher.find()) throw new IOException("ID 标签不唯一");
        return result;
    }

    private static XmlGuard parseXml(String xml) throws IOException {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            org.xml.sax.XMLReader reader = factory.newSAXParser().getXMLReader();
            XmlGuard guard = new XmlGuard(xml);
            reader.setContentHandler(guard);
            reader.setErrorHandler(guard);
            reader.parse(new InputSource(new StringReader(xml)));
            guard.finish();
            return guard;
        } catch (Exception failure) {
            throw new IOException("XML 无法解析", failure);
        }
    }

    private static final class XmlGuard extends DefaultHandler {
        final String original;
        final Map<String, String> values = new HashMap<>();
        String root;
        int depth;
        String leaf;
        StringBuilder text;
        boolean canRewrite = true;

        XmlGuard(String original) { this.original = original; }

        @Override public void startElement(String uri, String local, String qualified, Attributes attributes)
                throws SAXException {
            depth++;
            if (depth == 1) root = qualified.isEmpty() ? local : qualified;
            String name = qualified.isEmpty() ? local : qualified;
            if ("id".equals(name) || "uid".equals(name) || "id3".equals(name)) {
                if (text != null || values.containsKey(name)) canRewrite = false;
                leaf = name;
                text = new StringBuilder();
            } else if (text != null) {
                canRewrite = false;
            }
            if ("zip_id".equals(name) || "packageId".equals(name) || "resId".equals(name)) canRewrite = false;
        }

        @Override public void characters(char[] chars, int offset, int length) {
            if (text != null) text.append(chars, offset, length);
        }

        @Override public void endElement(String uri, String local, String qualified) {
            String name = qualified.isEmpty() ? local : qualified;
            if (text != null && name.equals(leaf)) {
                values.put(name, text.toString().trim());
                text = null;
                leaf = null;
            }
            depth--;
        }

        @Override public void error(org.xml.sax.SAXParseException error) throws SAXException { throw error; }
        @Override public void fatalError(org.xml.sax.SAXParseException error) throws SAXException { throw error; }

        void finish() throws IOException {
            if (depth != 0 || root == null) throw new IOException("XML 不完整");
            if (!values.containsKey("id") && !values.containsKey("id3"))
                throw new IOException("ITZ 清单没有资源 ID");
            for (String name : Arrays.asList("id", "uid", "id3")) {
                String value = values.get(name);
                if (value == null || value.isEmpty()) { canRewrite = false; continue; }
                if (countLiteral(name, value) != 1) canRewrite = false;
            }
        }

        private int countLiteral(String tag, String value) {
            Matcher matcher = Pattern.compile("(?s)<" + tag + ">[^<]*</" + tag + ">").matcher(original);
            int count = 0;
            while (matcher.find()) count++;
            return count;
        }
    }

    static void requireNumericId(String id) throws IOException {
        if (id == null || !id.matches("[0-9]{5,18}")) throw new IOException("本地资源 ID 不符合数字协议");
    }

    private static String utf8(byte[] bytes) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException error) {
            throw new IOException("ZIP 名称或 XML 不是有效 UTF-8", error);
        }
    }

    /** SFNT/glyf structural checks precede the real Android Typeface builder. */
    static void validateTrueType(File font, Checkpoint check) throws IOException {
        if (font.length() < 12 || sniff(font) != Kind.TTF)
            throw new IOException("不是受支持的原始 TrueType TTF（OTF/TTC 不支持）");
        try (RandomAccessFile in = new RandomAccessFile(font, "r")) {
            in.readInt();
            int count = in.readUnsignedShort();
            if (count < 7 || 12L + count * 16L > in.length()) throw new IOException("TTF 表目录无效");
            in.skipBytes(6);
            Map<String, long[]> tables = new HashMap<>();
            List<long[]> ranges = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                check.check();
                byte[] name = new byte[4];
                in.readFully(name);
                String tag = new String(name, StandardCharsets.US_ASCII);
                in.readInt();
                long offset = in.readInt() & 0xffffffffL;
                long length = in.readInt() & 0xffffffffL;
                if (offset < 12L + count * 16L || offset + length > in.length() || (offset & 3) != 0
                        || tables.put(tag, new long[]{offset, length}) != null)
                    throw new IOException("TTF 表偏移、长度或名称无效");
                if (length > 0) ranges.add(new long[]{offset, offset + length});
            }
            ranges.sort((a, b) -> Long.compare(a[0], b[0]));
            long end = 0;
            for (long[] range : ranges) {
                if (range[0] < end) throw new IOException("TTF 表相互重叠");
                end = range[1];
            }
            for (String required : Arrays.asList("head", "hhea", "hmtx", "maxp", "cmap", "loca", "glyf"))
                if (!tables.containsKey(required)) throw new IOException("TTF 缺少 " + required + " 表");
            long[] head = tables.get("head");
            long[] maxp = tables.get("maxp");
            if (head[1] < 54 || maxp[1] < 6 || tables.get("cmap")[1] < 4)
                throw new IOException("TTF 核心表被截断");
            in.seek(head[0] + 12);
            if (in.readInt() != 0x5f0f3cf5) throw new IOException("TTF head 魔数无效");
            in.seek(head[0] + 50);
            int locaFormat = in.readShort();
            if (locaFormat != 0 && locaFormat != 1) throw new IOException("TTF loca 格式无效");
            in.seek(maxp[0] + 4);
            int glyphs = in.readUnsignedShort();
            if (glyphs == 0) throw new IOException("TTF 没有字形");
            long[] loca = tables.get("loca");
            long glyfLength = tables.get("glyf")[1];
            if (loca[1] < (glyphs + 1L) * (locaFormat == 0 ? 2 : 4))
                throw new IOException("TTF loca 字形索引被截断");
            in.seek(loca[0]);
            long previous = 0;
            for (int glyph = 0; glyph <= glyphs; glyph++) {
                check.check();
                long next = locaFormat == 0 ? in.readUnsignedShort() * 2L : in.readInt() & 0xffffffffL;
                if (next < previous || next > glyfLength) throw new IOException("TTF 字形索引越界");
                previous = next;
            }
        }
    }

    /** Bounded ISO BMFF box walk, with the SAME header rule used by sniff. */
    static void validateMp4(File video, Checkpoint check) throws IOException {
        if (video.length() < 24 || sniff(video) != Kind.MP4)
            throw new IOException("不是受支持的 MP4 文件");
        boolean ftyp = false;
        boolean moov = false;
        boolean mdat = false;
        long position = 0;
        int boxes = 0;
        try (RandomAccessFile file = new RandomAccessFile(video, "r")) {
            while (position < file.length()) {
                check.check();
                if (++boxes > 10000) throw new IOException("MP4 容器目录超过上限");
                long[] box = bmffBox(file, position);
                if (box == null) throw new IOException("MP4 box 长度被截断或越界");
                long size = box[0];
                int type = (int) box[1];
                int header = (int) box[2];
                if (type == 0x66747970) {
                    if (ftyp || !validFtyp(box)) throw new IOException("MP4 ftyp 无效或重复");
                    ftyp = true;
                } else if (!ftyp && !bmffPrefixType(type)) {
                    throw new IOException("MP4 ftyp 前存在非头部填充的内容");
                }
                if (type == 0x75756964 && size < header + 16) throw new IOException("MP4 uuid box 被截断");
                if (type == 0x6d6f6f76) moov = true;
                if (type == 0x6d646174 && size > header) mdat = true;
                position += size;
            }
        }
        if (!ftyp || !moov || !mdat) throw new IOException("MP4 没有视频类型、元数据或媒体正文");
    }
}
