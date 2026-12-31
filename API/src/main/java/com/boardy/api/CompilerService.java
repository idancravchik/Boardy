package com.boardy.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

public class CompilerService {
    private static final Logger log = LoggerFactory.getLogger(CompilerService.class);

    private final String arduinoCliPath;
    private final String fqbn;
    private final long timeoutSeconds;

    public CompilerService(String arduinoCliPath, String fqbn, long timeoutSeconds) {
        this.arduinoCliPath = arduinoCliPath;
        this.fqbn = fqbn;
        this.timeoutSeconds = timeoutSeconds;
    }
    //---------------------------------------------------------------------------------------------------
    public byte[] compile(String code) throws IOException, InterruptedException {
        Path workDir = Files.createTempDirectory("ch552-"); //יוצר תקייה לבנייה
        try {
            //יוצר תיקיית פרויקט לפי מה שארדואינו צריכים לקומפילציה
            Path sketchDir = Files.createDirectory(workDir.resolve("sketch"));
            Path outDir = Files.createDirectory(workDir.resolve("out"));
            Files.writeString(sketchDir.resolve("sketch.ino"), code, StandardCharsets.UTF_8);

            ProcessBuilder pb = new ProcessBuilder(arduinoCliPath, "compile", "--fqbn", fqbn, "--output-dir", outDir.toString(), sketchDir.toString());
            pb.redirectErrorStream(true);

            Process process = pb.start();
            CompletableFuture<byte[]> outputFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return process.getInputStream().readAllBytes();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });

            //פעולה שממתינה לסיום הטיימאאוט ומוחקת הכל ויוצאת מהתהליך
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                outputFuture.cancel(true);
                throw new CompilationTimeoutException("Compilation timed out after " + timeoutSeconds + " seconds");
            }

            String output;
            try {
                output = new String(outputFuture.get(), StandardCharsets.UTF_8).trim();
            } catch (ExecutionException e) {
                throw new IOException("Failed to read compiler output", e.getCause());
            }

            //שגיאת קומפילציה
            if (process.exitValue() != 0) {
                log.warn("Compilation failed: {}", output);
                throw new CompilationException(output.isBlank() ? "Compilation failed" : output);
            }

            //מחזיר את הקובץ המקומפל
            Path binFile = findFile(outDir, ".bin");
            if (binFile != null) {
                return Files.readAllBytes(binFile);
            }

            //ממיר את הקובץ המקומפל להקסדצימלי
            Path hexFile = findFile(outDir, ".hex");
            if (hexFile != null) {
                byte[] bin = hexToBin(Files.readString(hexFile, StandardCharsets.US_ASCII));
                return bin;
            }

            throw new IOException("No compiled firmware output found");
        } finally {
            //לבסוף מוחק את הקבצי בנייה
            deleteFiles(workDir);
        }
    }

    private static Path findFile(Path dir, String extension) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            //נכנס לתיקייה בנתיב שקיבל ומוצא את הקובץ שמסתיים בסיומת שביקשו ומחזיר את השם שלה
            return files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(extension)).findFirst().orElse(null);
        }
    }

    private static byte[] hexToBin(String hex) {
        Map<Integer, Byte> memory = new HashMap<>();
        int maxAddr = -1;

        for (String rawLine : hex.split("\\R")) {
            String line = rawLine.trim();
            if (!line.startsWith(":") || line.length() < 11) {
                continue;
            }
            int length = Integer.parseInt(line.substring(1, 3), 16);
            int addr = Integer.parseInt(line.substring(3, 7), 16);
            int type = Integer.parseInt(line.substring(7, 9), 16);

            if (type == 0x00) {
                for (int i = 0; i < length; i++) {
                    int pos = 9 + i * 2;
                    byte value = (byte) Integer.parseInt(line.substring(pos, pos + 2), 16);
                    memory.put(addr + i, value);
                    if (addr + i > maxAddr) {
                        maxAddr = addr + i;
                    }
                }
            } else if (type == 0x01) {
                break;
            }
        }

        if (maxAddr < 0) {
            return new byte[0];
        }

        byte[] result = new byte[maxAddr + 1];
        Arrays.fill(result, (byte) 0xFF);
        for (Map.Entry<Integer, Byte> entry : memory.entrySet()) {
            result[entry.getKey()] = entry.getValue();
        }
        return result;
    }

    private static void deleteFiles(Path dir) {
        //מוחק את כל קבצי הבנייה הזמניים של הקומפיילר
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    log.warn("מחיקת הקבצים נכשלה", e);
                }
            });
        } catch (IOException e) {
            log.warn("מחיקת הקבצים נכשלה", e);
        }
    }

    //----------------------------------------------------------------------------------------------------
    //הגדרת המחלקות של שגיאות הקומפילציה
    public static class CompilationException extends RuntimeException {
        public CompilationException(String message) {
            super(message);
        }
    }
    public static class CompilationTimeoutException extends RuntimeException {
        public CompilationTimeoutException(String message) {
            super(message);
        }
    }
}
