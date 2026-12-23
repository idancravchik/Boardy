package com.example.devbox;

import android.content.Intent;
import android.graphics.drawable.Animatable;
import android.hardware.usb.UsbDevice;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.devbox.ui.DepthButton;
import com.example.devbox.ui.UploadHoldButton;
import com.flashingservice.Ch55xCdcFlasher;
import com.flashingservice.FlasherCallback;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class UploaderActivity extends AppCompatActivity {

    //-------------------אלמנטים----------------------------
    private UploadHoldButton btnUpload;
    private ImageView loaderAvd;
    private ImageView btnBack;
    private DepthButton btnHome;
    private DepthButton btnConsole;
    private TextView tvUpload;
    private TextView tvUploadHint;
    private TextView tvProjectName;
    private TextView tvLoaderText;
    private TextView tvUploadCompleted;
    private ViewFlipper vfUploader;
    //-------------------שירותים----------------------------
    private Ch55xCdcFlasher flasher;
    private MediaPlayer mp;
    private final OkHttpClient client = new OkHttpClient(); //קליינט שליחת בקשות HTTP
    MediaType mediaType = MediaType.get("text/plain; charset=utf-8"); //קבוע סוג הקלט לבקשת HTTP
    //-------------------משתנים ותכונות---------------------
    enum UploaderState {
        CONNECTION_COMPILATION,
        UPLOAD_READY,
        UPLOAD_FINISHED
    }
    private String cCode; // הקוד מהגנרטור בC שמקבלים באינטנט
    private byte[] firmwareBin; // הקוד הבינארי אחרי הקומפילציה
    private String projectName; // שם הפרויקט שמקבלים באינטנט
    private UsbDevice device;
    private String testing = "";
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_uploader);

        //--------------הגדרות ואיפוסים-------------------------
        Intent intent = getIntent(); // קבלת המידע להעלאה מהעורך קוד
        cCode = intent.getStringExtra("cCode");
        projectName = intent.getStringExtra("projectName");

        vfUploader = findViewById(R.id.vfUploader);
        tvUpload = findViewById(R.id.tvUpload);
        tvUploadHint = findViewById(R.id.tvUploadHint);
        tvProjectName = findViewById(R.id.tvProjectName);
        tvLoaderText = findViewById(R.id.tvLoaderText);
        tvUploadCompleted = findViewById(R.id.tvUploadCompleted);
        btnBack = findViewById(R.id.btnBack);
        btnHome = findViewById(R.id.btnHome);
        btnConsole = findViewById(R.id.btnConsole);

        btnUpload = findViewById(R.id.btUpload);
        loaderAvd = findViewById(R.id.imgloader);

        flasher = new Ch55xCdcFlasher(this);
        mp = MediaPlayer.create(this, R.raw.se_upload_success);

        //----------------קוד תהליך----------------
        tvProjectName.setText(projectName); //מעצב את הלוח
        updateProcess(UploaderState.CONNECTION_COMPILATION);


        //----------------ליסנרים------------------
        //קולבק של המתנה לחיבור הלוח ומעבר לקומפילציה בסוף!
        flasher.startWatchingBoard(new Ch55xCdcFlasher.BoardConnectionListener() {
            @Override
            public void onBoardReady(UsbDevice cdcDevice) {
                device = cdcDevice; //שומר את ההלוח שמחובר
                mp.start();
                tvLoaderText.setText("מכין קובץ להעלאה...");
                tvUploadCompleted.setVisibility(View.VISIBLE); //מראה את הטקסט של החיבור הושלם
                compileCode(); //שולח את הקוד לקומפילציה
            }

            @Override
            public void onBoardDisconnected() {
                Toast.makeText(UploaderActivity.this, "הלוח נותק", Toast.LENGTH_SHORT).show();
                tvUploadCompleted.setVisibility(View.INVISIBLE);
                device = null;
                updateProcess(UploaderState.CONNECTION_COMPILATION);
            }

            @Override
            public void onPermissionDenied() {
                Toast.makeText(UploaderActivity.this, "נדרשת הרשאת USB כדי להתחבר ללוח", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(Throwable error) {
                Log.d("UPLOADER", "USB connection error", error);
                Toast.makeText(UploaderActivity.this, "שגיאה בחיבור ללוח", Toast.LENGTH_SHORT).show();
            }
        });
        // חזרה לעמוד קודם
        btnBack.setOnClickListener(v -> finish());
        //חזרה למסך הבית
        btnHome.setOnClickListener(view -> {
            startActivity(new Intent(UploaderActivity.this, MainActivity.class));
            finish();
        });
        btnConsole.setOnClickListener(view -> {
            startActivity(new Intent(UploaderActivity.this, ConsoleActivity.class));
            finish();
        });
        //העלאת הקוד בסוף הכפתור
        btnUpload.setOnUploadTriggerListener(() -> {
            tvUpload.setText("מעלה...");
            tvUploadHint.setText("צורב קוד ללוח, אל תנתקו את הכבל...");
            flashBoard(); //העלאת הקוד!!!
        });
        //-----------------------------------------

    }



    public void updateProcess(@NonNull UploaderState state) {
        switch (state) {
            case CONNECTION_COMPILATION:
                vfUploader.setDisplayedChild(0);
                ((Animatable)loaderAvd.getDrawable()).start(); //ניגש שתמונה שבפנים כאנימציה (המרה למטה) ומתחיל אותה
                break;
            case UPLOAD_READY:
                ((Animatable)loaderAvd.getDrawable()).stop();
                vfUploader.setDisplayedChild(1);
                break;
            case UPLOAD_FINISHED:
                vfUploader.setDisplayedChild(2);
                break;
        }
    }

    private void flashBoard() {
        flasher.flash(device, firmwareBin, new FlasherCallback() {
            @Override
            public void onProgress(int percent, int currentBytes, int totalBytes) {

            }

            @Override
            public void onStatus(String message) {
                Log.d("UPLOADER", message);
            }

            @Override
            public void onSuccess() {
                btnUpload.playFinishAnimation(() -> updateProcess(UploaderState.UPLOAD_FINISHED));
                if (flasher != null) {
                    flasher.stopWatchingBoard();
                }
            }

            @Override
            public void onError(Throwable error) {
                Log.e("UPLOADER", "Flash error", error);
                Toast.makeText(UploaderActivity.this, "שגיאה בצריבה: " + error.getMessage(), Toast.LENGTH_LONG).show();
                btnUpload.reset();
                tvUpload.setText("לחצו והחזיקו להעלאה");
                tvUploadHint.setText("החזיקו את האצבע עד שהטבעת תתמלא");
                updateProcess(UploaderState.CONNECTION_COMPILATION);
            }
        });
    }

    private void compileCode() {
        Log.d("UPLOADER", cCode);
        RequestBody body = RequestBody.create(cCode, mediaType); //יוצר בקשה בפורמט הנכון מהקוד C
        Request request = new Request.Builder().url("https://ccompilerv1.shirbut-design.com/compile?format=bin").post(body).build(); //בונה את הבקשה

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                Log.e("UPLOADER", "request failed", e);
                runOnUiThread(() -> {
                    tvLoaderText.setText("שגיאה בהכנת הקוד, נסו לחבר מחדש");
                    Toast.makeText(UploaderActivity.this, "שגיאה בהכנת הקוד — בדקו חיבור לאינטרנט ונסו שוב", Toast.LENGTH_LONG).show();
                });
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                if (response.isSuccessful() && response.body() != null) {
                    firmwareBin = response.body().bytes();
                    Log.d("UPLOADER", "Compiled binary size: " + firmwareBin.length + " bytes");
                    runOnUiThread(() -> {
                        updateProcess(UploaderState.UPLOAD_READY);
                    });


                } else {
                    Log.e("Uploader", "request error: " + response.code());
                    if (response.body() != null) {
                        Log.e("Uploader", "request error: " + response.body().string());
                    }
                    runOnUiThread(() -> {
                        tvLoaderText.setText("שגיאה בהכנת הקוד, נסו לחבר מחדש");
                        Toast.makeText(UploaderActivity.this, "שגיאה בהכנת הקוד — בדקו חיבור לאינטרנט ונסו שוב", Toast.LENGTH_LONG).show();
                    });
                }
            }
        });
    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (flasher != null) {
            flasher.release();
        }
    }

}
