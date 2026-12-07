package com.dianshi.ops.export;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 导出文件落盘与摘要（T090）：文件内容与 {@code export_task.file_digest} 一一对应。
 */
@Component
public class ExportFileStore {

    private final Path directory;

    public ExportFileStore(@Value("${dianshi.export.dir:exports}") String directory) {
        this.directory = Path.of(directory);
    }

    /** 写入导出文件并返回摘要与路径。 */
    public StoredFile write(String taskNo, byte[] content) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(taskNo + ".json");
            Files.write(file, content);
            return new StoredFile(sha256(content), file.toString());
        } catch (IOException ex) {
            throw new UncheckedIOException("导出文件写入失败：" + taskNo, ex);
        }
    }

    /** 读取导出文件内容。 */
    public byte[] read(String taskNo) {
        try {
            return Files.readAllBytes(directory.resolve(taskNo + ".json"));
        } catch (IOException ex) {
            throw new UncheckedIOException("导出文件读取失败：" + taskNo, ex);
        }
    }

    /** 计算 SHA-256 十六进制摘要。 */
    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /** 写入结果：摘要 + 文件路径。 */
    public record StoredFile(String digest, String path) {
    }
}
