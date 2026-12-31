package com.boardy.api;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.Handler;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;


/*
הקובץ הזה מפעיל את הAPI, מקבל את הנקודות קצה וקורא לפעולות העזר בקובץ השני
*/

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class); //זה האחראי על לשלוח לוגים ושגיאות
    private static final int MAX_CODE_SIZE_BYTES = 65536; //כמות הבייטים המקסימלית שהקומפיילר של ארדואינו מסכים לקבל

    public static void main(String[] args) {
        //יצירת אובייקט הקומפיילר והAPI
        int port = envInt("PORT", 8000);
        String arduinoCli = env("ARDUINO_CLI_PATH", "arduino-cli");
        String fqbn = env("CH552_FQBN", "CH55xDuino:mcs51:ch552:clock=24internal,usb_settings=usbcdc");
        long timeoutSeconds = envInt("COMPILATION_TIMEOUT_SECONDS", 30);

        CompilerService compiler = new CompilerService(arduinoCli, fqbn, timeoutSeconds);
        Javalin api = Javalin.create();

        //זה הנקודות קצה של הAPI

        api.get("/health", new Handler() {
            @Override
            public void handle(@NotNull Context ctx) throws Exception {
                ctx.result("ok");
            }
        });

        api.post("/compile", ctx -> {
            String code = ctx.body();
            if (code.isBlank()) {
                ctx.status(422).result("הקוד ריק או לא נשלח");
                return;
            }
            if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_SIZE_BYTES) {
                ctx.status(422).result("הקוד עבר את מכסת הגודל המקסימלי");
                return;
            }

            //שולח את הקוד לקומפילציה, מגדיר את ההדרים, ומחזיר ללקוח
            byte[] firmware = compiler.compile(code);
            ctx.contentType("application/octet-stream");
            ctx.header("Content-Disposition", "attachment; filename=\"firmware.bin\"");
            ctx.result(firmware);
        });

        //שגיאות בשרת הקומפילציה
        api.exception(CompilerService.CompilationException.class, (e, ctx) -> {
            ctx.status(400).result(e.getMessage());
        });

        api.exception(CompilerService.CompilationTimeoutException.class, (e, ctx) -> {
            ctx.status(504).result(e.getMessage());
        });
        //שגיאה כללית פנימית
        api.exception(Exception.class, (e, ctx) -> {
            log.error("Unhandled server error", e);
            ctx.status(500).result("Internal server error");
        });

        api.start(port);
    }


    //פעולות שמאתרות משתני סביבה ומחזירות אותם ואם לא אז מחזירות את הערך שקיבלו
    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return value.trim();
    }
    private static int envInt(String name, int defaultValue) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return Integer.parseInt(value.trim());
    }
}
