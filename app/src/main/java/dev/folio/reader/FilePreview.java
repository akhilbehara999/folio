package dev.folio.reader;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class FilePreview {
    private static final int MAX_PART = 4 * 1024 * 1024;
    private static final int MAX_TABLE_ROWS = 10000;
    private static final int MAX_TABLE_COLUMNS = 256;
    private static final int MAX_SECTIONS = 100;
    private static final int MAX_PREVIEW_CHARACTERS = 8 * 1024 * 1024;

    enum Format {
        PDF("PDF", 0xFFFBE8E5, 0xFF9F3D32),
        WORD("Word", 0xFFE5EDFE, 0xFF3159A6),
        SHEET("Sheets", 0xFFE1F2E8, 0xFF256847),
        SLIDES("Slides", 0xFFFCEBD8, 0xFFA24E22),
        IMAGE("Images", 0xFFF0E6FC, 0xFF774898),
        BOOK("EPUB", 0xFFF6E8EF, 0xFF8E4568),
        TEXT("Text", 0xFFE6ECEE, 0xFF41636C),
        UNKNOWN("File", 0xFFECEAF0, 0xFF5C5667);

        final String label;
        final int background;
        final int ink;

        Format(String label, int background, int ink) {
            this.label = label;
            this.background = background;
            this.ink = ink;
        }
    }

    record Page(String title, String html) {}

    static Format format(String name, String mime) {
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        Format byName = switch (extension) {
            case "pdf" -> Format.PDF;
            case "docx" -> Format.WORD;
            case "xlsx", "csv", "tsv" -> Format.SHEET;
            case "pptx" -> Format.SLIDES;
            case "ods" -> Format.SHEET;
            case "rar","zip","cbz","odt","odp","epub" -> Format.BOOK;
            case "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif", "ico" -> Format.IMAGE;
            case "txt", "md", "json", "xml", "yaml", "yml", "log", "ini", "html", "htm", "rtf" -> Format.TEXT;
            default -> Format.UNKNOWN;
        };
        if (byName != Format.UNKNOWN || mime == null) return byName;
        return switch (mime.toLowerCase(Locale.ROOT)) {
            case "application/pdf" -> Format.PDF;
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> Format.WORD;
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "text/tab-separated-values" -> Format.SHEET;
            case "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> Format.SLIDES;
            case "application/epub+zip" -> Format.BOOK;
            case "application/json", "application/xml" -> Format.TEXT;
            default -> mime.startsWith("image/") ? Format.IMAGE
                    : mime.startsWith("text/") ? Format.TEXT : Format.UNKNOWN;
        };
    }

    static boolean delimited(String name, String mime) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".csv") || lower.endsWith(".tsv")
                || "text/csv".equals(mime) || "text/tab-separated-values".equals(mime);
    }

    static Page markdown(InputStream input) throws IOException {
        String text=escape(decode(read(input)));
        StringBuilder body=new StringBuilder();
        for(String line:text.split("\n")){
            String tag=line.startsWith("# ")?"h1":line.startsWith("## ")?"h2":line.startsWith("### ")?"h3":"p";
            body.append("<").append(tag).append(">");
            if(!tag.equals("p"))line=line.substring(line.indexOf(' ')+1);
            if(line.startsWith("- "))line="• "+line.substring(2);
            body.append(line.replaceAll("[*][*]([^*]+)[*][*]","<strong>$1</strong>"))
                .append("</").append(tag).append(">");
            if(body.length()>MAX_PREVIEW_CHARACTERS)break;
        }
        return new Page("Markdown",body.toString());
    }

    static Page text(InputStream input) throws IOException {
        return new Page("Text", "<pre>" + escape(decode(read(input))) + "</pre>");
    }

    static Page delimited(InputStream input, String name, String mime) throws IOException {
        char separator = name.toLowerCase(Locale.ROOT).endsWith(".tsv") || "text/tab-separated-values".equals(mime)
                ? '\t' : ',';
        String source = decode(read(input));
        List<List<String>> rows = new ArrayList<>();
        int cellCount = 0;
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean pendingField = false;
        boolean truncated = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '"' && (quoted || !pendingField)) {
                pendingField = true;
                if (quoted && i + 1 < source.length() && source.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && (c == separator || c == '\n' || c == '\r')) {
                if (row.size() < MAX_TABLE_COLUMNS) row.add(field.toString());
                else truncated = true;
                field.setLength(0);
                pendingField = false;
                if (c == separator) continue;
                if (c == '\r' && i + 1 < source.length() && source.charAt(i + 1) == '\n') i++;
                cellCount += row.size();
                rows.add(row);
                row = new ArrayList<>();
                if (rows.size() == MAX_TABLE_ROWS || cellCount >= 200000) {
                    truncated |= i + 1 < source.length();
                    return new Page("Table", table(rows, truncated));
                }
            } else {
                field.append(c);
                pendingField = true;
            }
        }
        if (pendingField || !row.isEmpty()) {
            if (row.size() < MAX_TABLE_COLUMNS) row.add(field.toString());
            else truncated = true;
            rows.add(row);
        }
        return new Page("Table", table(rows, truncated));
    }

    // Private documents supply memory-backed parts, without writing a decrypted archive.
    interface Parts {
        ZipEntry getEntry(String path);
        InputStream getInputStream(ZipEntry entry)throws IOException;
        java.util.Enumeration<? extends ZipEntry> entries();
    }
    private record DiskParts(ZipFile file) implements Parts {
        public ZipEntry getEntry(String path){return file.getEntry(path);}
        public InputStream getInputStream(ZipEntry entry)throws IOException{return file.getInputStream(entry);}
        public java.util.Enumeration<? extends ZipEntry> entries(){return file.entries();}
    }
    static List<Page> officeOrBook(ZipFile file,Format format)throws Exception{return officeOrBook(new DiskParts(file),format);}
    static List<Page> archive(ZipFile file,String name)throws Exception{return archive(new DiskParts(file),name);}
    static XmlPullParser parser(ZipFile file,String path)throws Exception{return parser(new DiskParts(file),path);}
    static List<String> slidePaths(ZipFile file)throws Exception{return slidePaths(new DiskParts(file));}
    static String transition(ZipFile file,String path)throws Exception{return transition(new DiskParts(file),path);}
    static String notePath(ZipFile file,int index)throws Exception{return notePath(new DiskParts(file),index);}
    static List<Page> officeOrBook(Parts zip, Format format) throws Exception {
        List<Page> pages = switch (format) {
            case SHEET -> workbook(zip);
            case BOOK -> ebook(zip);
            default -> throw new IOException("This file format is unavailable.");
        };
        if (pages.isEmpty()) throw new IOException("The file contains no readable pages.");
        return pages;
    }

    private static List<Page> workbook(Parts zip) throws Exception {
        List<String> formats = numberFormats(zip);
        Map<String, String> links = relationships(zip, "xl/_rels/workbook.xml.rels", "xl/workbook.xml");
        List<String> shared = new ArrayList<>();
        if (zip.getEntry("xl/sharedStrings.xml") != null) {
            XmlPullParser xml = parser(zip, "xl/sharedStrings.xml");
            StringBuilder item = new StringBuilder();
            for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                if (event == XmlPullParser.START_TAG && "t".equals(xml.getName())) item.append(xml.nextText());
                if (event == XmlPullParser.END_TAG && "si".equals(xml.getName())) {
                    shared.add(item.toString());
                    item.setLength(0);
                }
            }
        }
        XmlPullParser xml = parser(zip, "xl/workbook.xml");
        List<Page> pages = new ArrayList<>();
        int total = 0;
        boolean use1904=false;
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if(event==XmlPullParser.START_TAG && "workbookPr".equals(xml.getName())){
                String setting=attribute(xml,"date1904");
                use1904="1".equals(setting)||"true".equals(setting);
            }
            if (event != XmlPullParser.START_TAG || !"sheet".equals(xml.getName())) continue;
            String name = attribute(xml, "name");
            String path = links.get(attribute(xml, "id"));
            if (path == null || zip.getEntry(path) == null) continue;
            String html = sheet(parser(zip, path), shared, formats,use1904);
            if (pages.size() >= MAX_SECTIONS - 1 || total + html.length() > MAX_PREVIEW_CHARACTERS) {
                addLimitPage(pages);
                break;
            }
            pages.add(new Page(name == null ? "Sheet " + (pages.size() + 1) : name, html));
            total += html.length();
        }
        return pages;
    }

    private static List<String> numberFormats(Parts zip) throws Exception {
        List<String> styles = new ArrayList<>();
        if (zip.getEntry("xl/styles.xml") == null) return styles;
        Map<String, String> custom = new HashMap<>();
        custom.put("9","0%");custom.put("10","0.00%");
        for(int i=14;i<=17;i++)custom.put(Integer.toString(i),"yyyy-mm-dd");
        XmlPullParser xml = parser(zip, "xl/styles.xml");
        boolean cells = false;
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event == XmlPullParser.START_TAG) {
                String name = xml.getName();
                if ("cellXfs".equals(name)) cells = true;
                if ("numFmt".equals(name)) custom.put(attribute(xml, "numFmtId"), attribute(xml, "formatCode"));
                if (cells && "xf".equals(name)) styles.add(custom.get(attribute(xml, "numFmtId")));
            } else if (event == XmlPullParser.END_TAG && "cellXfs".equals(xml.getName())) cells = false;
        }
        return styles;
    }

    private static String number(String value, String style, List<String> formats,boolean use1904) {
        try {
            java.math.BigDecimal n = new java.math.BigDecimal(value);
            if (Math.abs((long)n.scale()) > 256) return value;
            if (style != null) {
                int index = Integer.parseInt(style);
                String pattern = index >= 0 && index < formats.size() ? formats.get(index) : null;
                if(pattern!=null){
                    if(pattern.matches("0([.]0{1,6})?%"))
                        return n.movePointRight(2).setScale(Math.max(0,pattern.length()-3),java.math.RoundingMode.HALF_UP).toPlainString()+"%";
                    if(pattern.matches("(?i)[ymd./ -]+")&&pattern.toLowerCase(Locale.ROOT).contains("d")&&n.signum()>=0&&n.compareTo(java.math.BigDecimal.valueOf(2957000))<0){
                        long days=n.longValue();
                        if(!use1904&&days==60)return "1900-02-29";
                        return (use1904?java.time.LocalDate.of(1904,1,1):java.time.LocalDate.of(1899,12,31))
                            .plusDays(!use1904&&days>60?days-1:days).toString();
                    }
                    if(pattern.matches("[$€£₹]#,##0[.]00"))
                        return pattern.charAt(0)+String.format(Locale.US,"%,.2f",n);
                }
                if (pattern != null && pattern.matches("0{2,64}") && n.stripTrailingZeros().scale() <= 0) {
                    String digits = n.abs().toBigIntegerExact().toString();
                    return (n.signum() < 0 ? "-" : "") +
                            pattern.substring(0, Math.max(0, pattern.length() - digits.length())) + digits;
                }
            }
            return value.indexOf('E') >= 0 || value.indexOf('e') >= 0 ? n.toPlainString() : value;
        } catch (NumberFormatException ignored) {
            return value;
        }
    }

    private static String sheet(XmlPullParser xml, List<String> shared, List<String> formats,boolean use1904) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        int cellCount = 0;
        List<String> row = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        String type = "";
        String style = null;
        String formula = "";
        int column = 0;
        boolean truncated = false;
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event == XmlPullParser.START_TAG) {
                switch (xml.getName()) {
                    case "c" -> {
                        column = column(attribute(xml, "r"), row.size());
                        type = attribute(xml, "t");
                        style = attribute(xml, "s");
                        formula = "";
                        value.setLength(0);
                    }
                    case "f" -> formula = xml.nextText();
                    case "v", "t" -> value.append(xml.nextText());
                    default -> { }
                }
            } else if (event == XmlPullParser.END_TAG) {
                if ("c".equals(xml.getName())) {
                    if (column < MAX_TABLE_COLUMNS) {
                        while (row.size() <= column) row.add("");
                        String text = cell(value.toString(), type, shared);
                        if (value.length() == 0 && !formula.isEmpty()) text = "=" + formula;
                        else if ((type == null || "n".equals(type)) && !text.isEmpty() && text.length() < 128)
                            text = number(text,style,formats,use1904);
                        row.set(column, text);
                    } else {
                        truncated = true;
                    }
                } else if ("row".equals(xml.getName())) {
                    if (rows.size() == MAX_TABLE_ROWS || cellCount >= 200000) {
                        truncated = true;
                        break;
                    }
                    cellCount += row.size();
                    rows.add(row);
                    row = new ArrayList<>();
                }
            }
        }
        return table(rows, truncated);
    }

    private static int column(String reference, int fallback) {
        if (reference == null) return fallback;
        int value = 0;
        for (int i = 0; i < reference.length(); i++) {
            char letter = reference.charAt(i);
            if (letter < 'A' || letter > 'Z') break;
            value = value * 26 + letter - 'A' + 1;
            if (value > MAX_TABLE_COLUMNS) return MAX_TABLE_COLUMNS;
        }
        return value == 0 ? fallback : value - 1;
    }

    private static String cell(String value, String type, List<String> shared) {
        if ("s".equals(type)) {
            try {
                int index = Integer.parseInt(value);
                if (index >= 0 && index < shared.size()) return shared.get(index);
            } catch (NumberFormatException ignored) {
                return value;
            }
        }
        if ("b".equals(type)) return "1".equals(value) ? "TRUE" : "FALSE";
        return value;
    }

    private static List<Page> ebook(Parts zip) throws Exception {
        XmlPullParser container = parser(zip, "META-INF/container.xml");
        String packagePath = null;
        for (int event = container.getEventType(); event != XmlPullParser.END_DOCUMENT; event = container.next()) {
            if (event == XmlPullParser.START_TAG && "rootfile".equals(container.getName())) {
                packagePath = attribute(container, "full-path");
                break;
            }
        }
        if (packagePath == null) throw new IOException("The EPUB reading order is missing.");
        XmlPullParser xml = parser(zip, packagePath);
        Map<String, String> manifest = new HashMap<>();
        List<Page> pages = new ArrayList<>();
        int total = 0;
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event != XmlPullParser.START_TAG) continue;
            if ("item".equals(xml.getName())) {
                manifest.put(attribute(xml, "id"), resolve(packagePath, attribute(xml, "href")));
            } else if ("itemref".equals(xml.getName())) {
                String path = manifest.get(attribute(xml, "idref"));
                if (path == null || zip.getEntry(path) == null) continue;
                String html = chapter(parser(zip, path));
                if (pages.size() >= MAX_SECTIONS - 1 || total + html.length() > MAX_PREVIEW_CHARACTERS) {
                    addLimitPage(pages);
                    break;
                }
                pages.add(new Page("Chapter " + (pages.size() + 1), html));
                total += html.length();
            }
        }
        return pages;
    }

    private static String chapter(XmlPullParser xml) throws Exception {
        StringBuilder body = new StringBuilder();
        boolean reading = false;
        int skipped = 0;
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event == XmlPullParser.START_TAG) {
                String tag = xml.getName();
                if ("body".equals(tag)) reading = true;
                if (!reading) continue;
                if (skipped > 0 || "script".equals(tag) || "style".equals(tag) || "svg".equals(tag)) {
                    skipped++;
                } else if ("br".equals(tag) || "hr".equals(tag)) {
                    body.append("<").append(tag).append(">");
                } else if (bookTag(tag)) {
                    body.append("<").append(tag).append(">");
                } else if ("img".equals(tag) && attribute(xml, "alt") != null) {
                    body.append(escape(attribute(xml, "alt")));
                }
            } else if (event == XmlPullParser.END_TAG && reading) {
                if (skipped > 0) skipped--;
                else if ("body".equals(xml.getName())) break;
                else if (bookTag(xml.getName())) body.append("</").append(xml.getName()).append(">");
            } else if (event == XmlPullParser.TEXT && reading && skipped == 0) {
                body.append(escape(xml.getText()));
            }
        }
        return body.toString().trim().isEmpty() ? "<p>No readable text in this section.</p>" : body.toString();
    }

    private static boolean bookTag(String tag) {
        return switch (tag) {
            case "h1", "h2", "h3", "h4", "p", "div", "section", "blockquote", "em", "strong", "i", "b",
                    "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td", "pre", "code", "sub", "sup" -> true;
            default -> false;
        };
    }

    private static Map<String, String> relationships(Parts zip, String path, String owner) throws Exception {
        Map<String, String> links = new HashMap<>();
        XmlPullParser xml = parser(zip, path);
        for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event == XmlPullParser.START_TAG && "Relationship".equals(xml.getName())
                    && !"External".equalsIgnoreCase(attribute(xml, "TargetMode"))) {
                links.put(attribute(xml, "Id"), resolve(owner, attribute(xml, "Target")));
            }
        }
        return links;
    }

    private static String resolve(String owner, String link) {
        if (link == null) return null;
        try {
            URI root = URI.create("/").resolve(new URI(null, null, owner, null));
            URI resolved = root.resolve(link.replace(" ", "%20")).normalize();
            String path = resolved.getPath();
            if (resolved.isAbsolute() || resolved.getAuthority() != null || path == null
                    || !path.startsWith("/") || path.startsWith("/../")) return null;
            return path.substring(1);
        } catch (Exception invalidPath) {
            return null;
        }
    }

    static List<String> slidePaths(Parts zip) throws Exception {
        String owner="ppt/presentation.xml";
        Map<String,String> rels=relationships(zip,"ppt/_rels/presentation.xml.rels",owner);
        XmlPullParser xml=parser(zip,owner);
        List<String> order=new ArrayList<>();
        while(xml.next()!=XmlPullParser.END_DOCUMENT){
            if(xml.getEventType()!=XmlPullParser.START_TAG || !"sldId".equals(xml.getName()))continue;
            for(int i=0;i<xml.getAttributeCount();i++){
                String path=rels.get(xml.getAttributeValue(i));
                if(path!=null && path.startsWith("ppt/slides/")){
                    order.add(path); break;
                }
            }
        }
        return order;
    }

    static String notePath(Parts zip,int index)throws Exception {
        String slide=slidePaths(zip).get(index);
        String rel="ppt/slides/_rels/"+slide.substring(slide.lastIndexOf('/')+1)+".rels";
        for(String path:relationships(zip,rel,slide).values())
            if(path!=null && path.startsWith("ppt/notesSlides/"))return path;
        return null;
    }

    static String transition(Parts zip,String path)throws Exception {
        XmlPullParser xml=parser(zip,path);
        boolean transition=false;
        while(xml.next()!=XmlPullParser.END_DOCUMENT){
            if(xml.getEventType()!=XmlPullParser.START_TAG)continue;
            if(transition){
                String effect=xml.getName();
                if("fade".equals(effect)||"cut".equals(effect))return effect;
                if("wipe".equals(effect)||"push".equals(effect)){
                    String dir=attribute(xml,"dir");
                    return effect+"-"+(dir!=null&&dir.matches("[lrud]")?dir:"l");
                }
                break;
            }
            transition="transition".equals(xml.getName());
        }
        return "";
    }

    static XmlPullParser parser(Parts zip, String path) throws Exception {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.isDirectory()) throw new IOException("The file is missing a required section.");
        try (InputStream input = zip.getInputStream(entry)) {
            XmlPullParser xml = Xml.newPullParser();
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
            xml.setInput(new ByteArrayInputStream(read(input)), null);
            return xml;
        }
    }

    private static String attribute(XmlPullParser xml, String name) {
        for (int i = 0; i < xml.getAttributeCount(); i++) {
            if (name.equals(xml.getAttributeName(i))) return xml.getAttributeValue(i);
        }
        return null;
    }

    private static void addLimitPage(List<Page> pages) {
        pages.add(new Page("Preview limit", "<p>The remaining sections exceed the preview limit.</p>"));
    }

    private static String table(List<List<String>> rows, boolean truncated) {
        if (rows.isEmpty()) return "<p>No cells to display.</p>";
        StringBuilder html = new StringBuilder("<table><tbody>");
        boolean sizeLimited = false;
        for (List<String> row : rows) {
            html.append("<tr>");
            for (String cell : row) {
                html.append("<td>").append(escape(cell)).append("</td>");
                if (html.length() >= MAX_PREVIEW_CHARACTERS / 2) {
                    sizeLimited = true;
                    break;
                }
            }
            html.append("</tr>");
            if (sizeLimited) break;
        }
        html.append("</tbody></table>");
        if (sizeLimited) html.append("<p>The remaining cells exceed the preview size limit.</p>");
        else if (truncated) html.append("<p>The table preview is limited to 10,000 rows, 256 columns or 200,000 cells.</p>");
        return html.toString();
    }

    private static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Preview canceled.");
            if (output.size() + count > MAX_PART) throw new IOException("This file has a section larger than the preview limit.");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String decode(byte[] data) {
        if (data.length >= 2) {
            int bom = (data[0] & 255) << 8 | (data[1] & 255);
            if (bom == 0xFEFF || bom == 0xFFFE) return new String(data, StandardCharsets.UTF_16);
        }
        String value = new String(data, StandardCharsets.UTF_8);
        return value.startsWith("\uFEFF") ? value.substring(1) : value;
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    static List<Page> archive(Parts zip,String name) throws Exception {
        List<Page> pages=new ArrayList<>();
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".zip")||lower.endsWith(".cbz")){
            List<String> names=new ArrayList<>();
            var entries=zip.entries();
            while(entries.hasMoreElements()&&names.size()<10000){
                ZipEntry e=entries.nextElement();
                if(!e.isDirectory())names.add(e.getName());
            }
            java.util.Collections.sort(names);
            StringBuilder index=new StringBuilder();
            for(String path:names){
                if(lower.endsWith(".cbz")&&format(path,null)==Format.IMAGE){
                    try(InputStream in=zip.getInputStream(zip.getEntry(path))){
                        String data=java.util.Base64.getEncoder().encodeToString(read(in));
                        if(index.length()+data.length()>MAX_PREVIEW_CHARACTERS){addLimitPage(pages);break;}
                        index.append(data);
                        pages.add(new Page(path,"<img style='width:100%' src='data:image/jpeg;base64,"+data+"'>"));
                    }
                }else if(lower.endsWith(".zip")){
                    index.append("<p>").append(escape(path)).append("</p>");
                    if(index.length()>MAX_PREVIEW_CHARACTERS)break;
                }
            }
            if(lower.endsWith(".zip"))pages.add(new Page("Contents",index.toString()));
        }else{
            XmlPullParser xml=parser(zip,"content.xml");
            StringBuilder html=new StringBuilder();
            boolean sheet=lower.endsWith(".ods");
            int total=0;
            for(int event=xml.getEventType();event!=XmlPullParser.END_DOCUMENT;event=xml.next()){
                String tag=xml.getName();
                if(event==XmlPullParser.TEXT)html.append(escape(xml.getText()));
                if(tag==null)continue;
                String element=switch(tag){
                    case "table" -> "table";
                    case "table-row" -> "tr";
                    case "table-cell","covered-table-cell" -> "td";
                    case "p" -> "p";
                    case "h" -> "h2";
                    default -> "";
                };
                if(!element.isEmpty())html.append(event==XmlPullParser.START_TAG?"<":"</").append(element).append(">");
                if(event==XmlPullParser.END_TAG&&("page".equals(tag)||sheet&&"table".equals(tag))){
                    pages.add(new Page((sheet?"Sheet ":"Slide ")+(pages.size()+1),html.toString()));
                    total+=html.length();html.setLength(0);
                }
                if(total+html.length()>MAX_PREVIEW_CHARACTERS||pages.size()>=MAX_SECTIONS){addLimitPage(pages);break;}
            }
            if(pages.isEmpty()&&html.length()>0)pages.add(new Page("Document",html.toString()));
        }
        if(pages.isEmpty())throw new IOException("The file contains no readable pages.");
        return pages;
    }

    private FilePreview() {}
}
