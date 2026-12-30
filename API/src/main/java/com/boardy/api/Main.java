package com.boardy.api;

import io.javalin.Javalin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);
    private static final int MAX_CODE_SIZE_BYTES = 64 * 1024;

    public static void main(String[] args) {
        int port = envInt("PORT", 8000);
        String arduinoCliPath = env("ARDUINO_CLI_PATH", "arduino-cli");
        String fqbn = env("CH552_FQBN", "CH55xDuino:mcs51:ch552:clock=24internal,usb_settings=usbcdc");
        long timeoutSeconds = envInt("COMPILATION_TIMEOUT_SECONDS", 30);
        int maxConcurrent = envInt("MAX_CONCURRENT_COMPILES", 2);

        CompilerService compiler = new CompilerService(arduinoCliPath, fqbn, timeoutSeconds, maxConcurrent);

        Javalin app = Javalin.create();

        app.get("/health", ctx -> ctx.result("ok"));

        app.post("/compile", ctx -> {
            String code = ctx.body();
            if (code.isBlank()) {
                ctx.status(422).result("Code is empty or missing.");
                return;
            }
            if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_SIZE_BYTES) {
                ctx.status(422).result("Code exceeds maximum allowed size of 64KB.");
                return;
            }

            byte[] firmware = compiler.compile(code);
            ctx.contentType("application/octet-stream");
            ctx.header("Content-Disposition", "attachment; filename=\"firmware.bin\"");
            ctx.result(firmware);
        });

        app.exception(CompilerService.CompilationException.class, (e, ctx) -> {
            ctx.status(400).result(e.getMessage());
        });

        app.exception(CompilerService.CompilationTimeoutException.class, (e, ctx) -> {
            ctx.status(504).result(e.getMessage());
        });

        app.exception(Exception.class, (e, ctx) -> {
            log.error("Unhandled server error", e);
            ctx.status(500).result("Internal server error");
        });

        app.start(port);
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? defaultValue : value.trim();
    }

    private static int envInt(String name, int defaultValue) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? defaultValue : Integer.parseInt(value.trim());
    }
}
