package com.example.devbox;


import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.serial.SerialPort;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.textfield.TextInputLayout;
import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.hoho.android.usbserial.util.SerialInputOutputManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class ConsoleActivity extends AppCompatActivity {

    private ImageView btnConnect;
    private ImageView btnSend;
    private ImageView btnBack;
    private TextView tvConsole;
    private ScrollView svConsole;
    private TextInputLayout etMessage;

    //תכונות ניהול USB
    private UsbManager usbManager; //מנהל את המכשירים המחוברים
    private UsbSerialPort port; //קו התקשורת והפרוטוקול
    private SerialInputOutputManager ioManager;

    int flags;
    boolean isConnected = false;



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_console);

        btnConnect = findViewById(R.id.btnConnect);
        btnSend = findViewById(R.id.btnSend);
        btnBack = findViewById(R.id.btnBack);
        tvConsole = findViewById(R.id.tvConsole);
        svConsole = findViewById(R.id.svConsole);
        etMessage = findViewById(R.id.etMessage);
        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        btnBack.setOnClickListener(view -> {
            startActivity(new Intent(ConsoleActivity.this, MainActivity.class));
            finish();
        });

        btnConnect.setOnClickListener(view ->  connect());
        btnSend.setOnClickListener(v -> sendMessage());
    }

    private void sendMessage() {
        if (!isConnected || port == null) {
            Toast.makeText(this, "הלוח לא מחובר", Toast.LENGTH_SHORT).show();
            return;
        }

        String msg = etMessage.getEditText().getText().toString();
        if (msg.isEmpty()) return;

        try {
            msg = msg + "\n";
            port.write(msg.getBytes(StandardCharsets.UTF_8), 1000);
            tvConsole.append(msg + "\n");
            etMessage.getEditText().setText("");
            svConsole.post(() -> svConsole.fullScroll(View.FOCUS_DOWN));
        } catch (IOException e) {
            Toast.makeText(this, "שגיאה בשליחה", Toast.LENGTH_SHORT).show();
        }
    }

    private void connect() {
        for (UsbDevice d : usbManager.getDeviceList().values()) {
            Log.d("USB_DEBUG", String.format("Found: VID=0x%04X, PID=0x%04X, Class=%d",
                    d.getVendorId(), d.getProductId(), d.getDeviceClass()));
        }
        List<UsbSerialDriver> devices = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager); //שם את כל המכשירים שמחורים ביחד ברשימה מקושרת
        Log.d("CONSOLE", devices.toString());
        if (!devices.isEmpty()) {
            UsbSerialDriver currentDevice = devices.get(0);
            if (usbManager.hasPermission(currentDevice.getDevice())) {
                connectToBoard(currentDevice);
            } else {
                Intent intent = new Intent("com.example.devbox.USB_PERMISSION");
                intent.setPackage(getPackageName()); // חובה באנדרואיד 14+ כדי שרק האפליקציה שלך תקבל את התשובה
                flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
                PendingIntent permissionIntent = PendingIntent.getBroadcast(this, 0, intent, flags);
                BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        unregisterReceiver(this);
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            Toast.makeText(ConsoleActivity.this,"מתחבר...", Toast.LENGTH_SHORT).show();
                            connectToBoard(currentDevice);
                        } else {
                            Toast.makeText(ConsoleActivity.this,"ההתחברות נכשלה", Toast.LENGTH_SHORT).show();
                        }
                    }
                };
                ContextCompat.registerReceiver(this, broadcastReceiver, new IntentFilter("com.example.devbox.USB_PERMISSION"), ContextCompat.RECEIVER_EXPORTED);
                usbManager.requestPermission(currentDevice.getDevice(), permissionIntent);


            }
        } else {
            Toast.makeText(this,"אין מכשיר שמחובר", Toast.LENGTH_SHORT).show();
        }
    }
    private void connectToBoard(UsbSerialDriver currentDevice) {
        try {
            UsbDeviceConnection connection = usbManager.openDevice(currentDevice.getDevice());

            //הגדרות שיטת התקשורת
            port = currentDevice.getPorts().get(0);
            port.open(connection);
            port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);// קצב שידור, גודל חבילה בביטים, איך מסמנים שנגמרה חבילה, חישוב אבטחה
            port.setDTR(true); // data terminal ready - אומר ללוח שאנחנו מוכנים לקבל מידע והוא יכול להתחיל לדבר
            isConnected = true;
            btnConnect.setVisibility(TextView.INVISIBLE);
            Toast.makeText(ConsoleActivity.this,"מחובר!", Toast.LENGTH_SHORT).show();


        } catch (IOException e) {
            Toast.makeText(ConsoleActivity.this,"ההתחברות נכשלה", Toast.LENGTH_SHORT).show();
            return;
        }
        ioManager = new SerialInputOutputManager(port, new SerialInputOutputManager.Listener() {
            @Override
            public void onNewData(byte[] bytes) {
                String newText = new String(bytes, StandardCharsets.UTF_8); //המרה של מערך בייטים למחרוזת
                //רץ על הקו המרכזי במקום ברקע של הניהול חיבורים כדי שיתעדכן
                runOnUiThread(() -> {
                    boolean wasAtBottom = !svConsole.canScrollVertically(1); //זה נכון כשהגלילה הכי למטה והיכולת לגלול עוד לא קיימת
                    tvConsole.append(newText);
                    if (wasAtBottom) {
                        svConsole.post(() -> svConsole.fullScroll(View.FOCUS_DOWN)); // גולל למטה
                    }
                });


            }
            @Override
            public void onRunError(Exception e) {
                runOnUiThread(() -> {
                    disconnect();
                    Toast.makeText(ConsoleActivity.this, "הלוח נותק", Toast.LENGTH_SHORT).show();
                });
            }
        });
        ioManager.start();

    }


    private void disconnect() {
        isConnected = false;
        if (ioManager != null) {
            ioManager.stop();
            ioManager = null;
        }
        if (port != null) {
            try {
                port.close();
            } catch (IOException e) {}

            port = null;
        }
        btnConnect.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        disconnect();
    }
}