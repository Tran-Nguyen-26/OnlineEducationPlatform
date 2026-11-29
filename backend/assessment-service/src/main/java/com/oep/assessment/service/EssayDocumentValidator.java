package com.oep.assessment.service;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Validates that essay submission files are real, text-searchable PDF or DOCX documents
 * (magic-byte check + text extraction with >= 50 Unicode words and >= 300 non-whitespace chars).
 */
@Component
public class EssayDocumentValidator {

    public record ValidationResult(int wordCount, int charCount) {}

    public static final int MIN_WORDS = 50;
    public static final int MIN_CHARS = 300;
    public static final long MAX_UNCOMPRESSED_DOCX_BYTES = 20L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 10_000;
    private static final Pattern WORD_PATTERN = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    /** Ensures the filename ends with .pdf or .docx (case-insensitive). */
    public void requireAllowedExtension(String fileName) {
        String lower = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".pdf") && !lower.endsWith(".docx")) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Chỉ chấp nhận tệp định dạng .pdf hoặc .docx cho bài nộp");
        }
    }

    /** Validates magic bytes, extracts text safely, and enforces minimum word/character thresholds. */
    public ValidationResult validate(String fileName, byte[] bytes) {
        requireAllowedExtension(fileName);
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp bài làm rỗng");
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        String rawText = lower.endsWith(".pdf") ? extractPdfText(bytes) : extractDocxText(bytes);
        String normalized = Normalizer.normalize(rawText == null ? "" : rawText, Normalizer.Form.NFC);

        int wordCount = countWords(normalized);
        int charCount = countNonWhitespaceChars(normalized);
        if (wordCount < MIN_WORDS || charCount < MIN_CHARS) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Tệp bài làm phải có tối thiểu " + MIN_WORDS + " từ và " + MIN_CHARS
                            + " ký tự có thể đọc được (hiện tại: " + wordCount + " từ, " + charCount
                            + " ký tự). Vui lòng không nộp tệp scan dạng ảnh.");
        }
        return new ValidationResult(wordCount, charCount);
    }

    private String extractPdfText(byte[] bytes) {
        if (!startsWith(bytes, PDF_MAGIC)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp PDF không hợp lệ (sai chữ ký tệp %PDF-)");
        }
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(doc);
        } catch (InvalidPasswordException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Tệp PDF được bảo vệ bằng mật khẩu — vui lòng gỡ mật khẩu trước khi nộp");
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể đọc nội dung tệp PDF");
        }
    }

    private String extractDocxText(byte[] bytes) {
        if (!isZipMagic(bytes)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp DOCX không hợp lệ (sai chữ ký ZIP PK)");
        }
        byte[] documentXml = readDocxDocumentXml(bytes);
        if (documentXml == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Tệp DOCX không hợp lệ (không tìm thấy word/document.xml)");
        }
        return parseWordDocumentXml(documentXml);
    }

    private byte[] readDocxDocumentXml(byte[] zipBytes) {
        byte[] buffer = new byte[8192];
        long totalUncompressed = 0;
        int entryCount = 0;
        byte[] documentXml = null;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp DOCX chứa quá nhiều mục nén");
                }
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                boolean isTarget = "word/document.xml".equals(entry.getName());
                ByteArrayOutputStream targetOut = isTarget ? new ByteArrayOutputStream() : null;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_DOCX_BYTES) {
                        throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                                "Tệp DOCX giải nén vượt quá giới hạn 20 MB");
                    }
                    if (targetOut != null) {
                        targetOut.write(buffer, 0, read);
                    }
                }
                if (targetOut != null) {
                    documentXml = targetOut.toByteArray();
                }
                zis.closeEntry();
            }
        } catch (BusinessException e) {
            throw e;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể giải nén tệp DOCX");
        }
        return documentXml;
    }

    private String parseWordDocumentXml(byte[] xmlBytes) {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);

        StringBuilder sb = new StringBuilder();
        boolean inTextElement = false;
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(new ByteArrayInputStream(xmlBytes), StandardCharsets.UTF_8.name());
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String localName = reader.getLocalName();
                    if ("t".equals(localName)) {
                        inTextElement = true;
                    } else if ("tab".equals(localName) || "br".equals(localName) || "cr".equals(localName)) {
                        sb.append(' ');
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (inTextElement) {
                        sb.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String localName = reader.getLocalName();
                    if ("t".equals(localName)) {
                        inTextElement = false;
                    } else if ("p".equals(localName)) {
                        sb.append('\n');
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể phân tích nội dung XML trong tệp DOCX");
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                    // ignore close failure
                }
            }
        }
        return sb.toString();
    }

    private static int countWords(String text) {
        Matcher matcher = WORD_PATTERN.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static int countNonWhitespaceChars(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                count++;
            }
        }
        return count;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    private static boolean isZipMagic(byte[] data) {
        return data.length >= 4
                && data[0] == 0x50
                && data[1] == 0x4B
                && data[2] == 0x03
                && data[3] == 0x04;
    }
}
