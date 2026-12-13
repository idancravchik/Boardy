package com.example.devbox;


import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;

import java.util.List;

public class ConsoleActivity extends AppCompatActivity {

    private ImageView btnConnect;
    private ImageView btnSend;
    private ImageView btnBack;
    private TextView tvConsole;

    private UsbManager usbManager; //מנהל את החיבור
    private UsbSerialPort port; //התקשורת עם החיבור עצמו

    int flags;



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_console);

        btnConnect = findViewById(R.id.btnConnect);
        btnSend = findViewById(R.id.btnSend);
        btnBack = findViewById(R.id.btnBack);
        tvConsole = findViewById(R.id.tvConsole);

        btnBack.setOnClickListener(view -> {
            startActivity(new Intent(ConsoleActivity.this, MainActivity.class));
            finish();
        });

        btnConnect.setOnClickListener(view ->  connect());
    }

    private void connect() {
        List<UsbSerialDriver> devices = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager); //שם את כל המכשירים שמחורים ביחד ברשימה מקושרת
        if (!devices.isEmpty()) {
            UsbSerialDriver currentDevice = devices.get(0);
            if (usbManager.hasPermission(currentDevice.getDevice())) {
                connectToBoard(currentDevice);
            } else {
                Intent intent = new Intent("com.example.devbox.USB_PERMISSION");
                intent.setPackage(getPackageName()); // חובה באנדרואיד 14+ כדי שרק האפליקציה שלך תקבל את התשובה
                flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
                PendingIntent permissionIntent = PendingIntent.getBroadcast(this, 0, intent, flags);
                usbManager.requestPermission(currentDevice.getDevice(), permissionIntent);

                BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            Toast.makeText(ConsoleActivity.this,"מתחבר...", Toast.LENGTH_SHORT).show();
                            connectToBoard(currentDevice);
                        } else {
                            Toast.makeText(ConsoleActivity.this,"ההתחברות נכשלה", Toast.LENGTH_SHORT).show();
                        }
                    }
                };
                registerReceiver(broadcastReceiver, new IntentFilter("com.example.devbox.USB_PERMISSION"), flags);

            }
        } else {
            Toast.makeText(this,"אין מכשיר שמחובר", Toast.LENGTH_SHORT).show();
        }
    }
    private void connectToBoard(UsbSerialDriver currentDevice) {

    }
}