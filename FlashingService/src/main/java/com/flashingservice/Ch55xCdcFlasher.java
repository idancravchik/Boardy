package com.flashingservice;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android USB Host library for flashing WCH CH552 microcontrollers over unified USB CDC (0x1209:0xC550).
 * Uses a single CDC Bulk transport for both Auto-Reset (0xFE) from user app ("1.xx") and flashing in bootloader ("2.xx").
 */
public class Ch55xCdcFlasher {

    public static final int VENDOR_ID = 0x1209;
    public static final int PRODUCT_ID = 0xC550;

    public static final byte MAGIC_RESET_BYTE = (byte) 0xFE;

    public static final byte CMD_HELLO = 0x01;
    public static final byte CMD_UNLOCK = 0x02;
    public static final byte CMD_ERASE = 0x03;
    public static final byte CMD_WRITE_BLOCK = 0x04;
    public static final byte CMD_VERIFY_CRC = 0x05;
    public static final byte CMD_REBOOT = 0x06;

    public static final int CHUNK_SIZE = 48;
    public static final int USB_TIMEOUT_MS = 2000;
    private static final String ACTION_USB_PERMISSION = "com.flashingservice.USB_PERMISSION";

    public interface PermissionCallback {
        void onPermissionResult(boolean granted);
    }

    /**
     * Listener for automatic CH552 board connection/disconnection events.
     * All callbacks are delivered on Android's Main (UI) thread.
     */
    public interface BoardConnectionListener {
        void onBoardReady(UsbDevice cdcDevice);

        void onBoardDisconnected();

        void onPermissionDenied();

        default void onError(Throwable error) {}
    }

    private final Context context;
    private final UsbManager usbManager;
    private final ExecutorService executor;
    private final Handler mainHandler;

    private BroadcastReceiver usbWatcherReceiver;
    private BroadcastReceiver permissionReceiver;
    private BoardConnectionListener connectionListener;
    private volatile boolean isWatching = false;
    private volatile boolean isFlashing = false;
    private volatile boolean isResetting = false;
    private volatile int resettingDeviceId = -1;
    private volatile boolean isPreparingDevice = false;
    private UsbDevice readyDevice = null;
    private Runnable pendingDisconnectRunnable = null;

    public Ch55xCdcFlasher(Context context) {
        this.context = context.getApplicationContext();
        this.usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        this.executor = Executors.newSingleThreadExecutor();
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    private static final FlasherCallback NO_OP_CALLBACK = new FlasherCallback() {
        @Override public void onProgress(int percent, int currentBytes, int totalBytes) {}
        @Override public void onStatus(String message) {}
        @Override public void onSuccess() {}
        @Override public void onError(Throwable error) {}
    };

    private FlasherCallback wrapMainThread(FlasherCallback callback) {
        if (callback == null) return NO_OP_CALLBACK;
        return new FlasherCallback() {
            @Override
            public void onProgress(int percent, int currentBytes, int totalBytes) {
                mainHandler.post(() -> callback.onProgress(percent, currentBytes, totalBytes));
            }

            @Override
            public void onStatus(String message) {
                mainHandler.post(() -> callback.onStatus(message));
            }

            @Override
            public void onSuccess() {
                mainHandler.post(callback::onSuccess);
            }

            @Override
            public void onError(Throwable error) {
                mainHandler.post(() -> callback.onError(error));
            }
        };
    }

    /**
     * Finds a connected CH552 CDC USB device matching VID 0x1209 and PID 0xC550.
     */
    public UsbDevice findDevice() {
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            if (device.getVendorId() == VENDOR_ID && device.getProductId() == PRODUCT_ID) {
                return device;
            }
        }
        return null;
    }

    public boolean isBootloaderDevice(UsbDevice device) {
        return device != null && isBootloaderVersion(device.getVersion());
    }

    static boolean isBootloaderVersion(String version) {
        return version != null && version.startsWith("2.");
    }

    public boolean hasPermission(UsbDevice device) {
        return usbManager.hasPermission(device);
    }

    public void requestPermission(UsbDevice device, PermissionCallback callback) {
        if (hasPermission(device)) {
            callback.onPermissionResult(true);
            return;
        }

        Intent intent = new Intent(ACTION_USB_PERMISSION);
        intent.setPackage(context.getPackageName());

        int flags = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent permissionIntent = PendingIntent.getBroadcast(context, 0, intent, flags);

        unregisterPermissionReceiver();

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                    unregisterPermissionReceiver();
                    boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                    callback.onPermissionResult(granted);
                }
            }
        };
        permissionReceiver = receiver;

        IntentFilter filter = new IntentFilter(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }

        usbManager.requestPermission(device, permissionIntent);
    }

    private void unregisterPermissionReceiver() {
        if (permissionReceiver != null) {
            unregisterReceiverQuietly(permissionReceiver);
            permissionReceiver = null;
        }
    }

    private void unregisterReceiverQuietly(BroadcastReceiver receiver) {
        try {
            context.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
            // Already unregistered
        }
    }

    public void startWatchingBoard(BoardConnectionListener listener) {
        stopWatchingBoard();
        if (listener == null) return;

        this.connectionListener = listener;
        this.isWatching = true;
        this.isResetting = false;
        this.resettingDeviceId = -1;
        this.isPreparingDevice = false;
        this.readyDevice = null;

        usbWatcherReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                if (!isWatching || intent == null) return;
                String action = intent.getAction();
                UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (dev == null || dev.getVendorId() != VENDOR_ID || dev.getProductId() != PRODUCT_ID) return;

                if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    handleDeviceAttached(dev);
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    handleDeviceDetached(dev);
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbWatcherReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(usbWatcherReceiver, filter);
        }

        checkAlreadyConnectedBoard();
    }

    public void stopWatchingBoard() {
        isWatching = false;
        isResetting = false;
        resettingDeviceId = -1;
        isPreparingDevice = false;
        readyDevice = null;
        connectionListener = null;

        cancelPendingDisconnect();

        if (usbWatcherReceiver != null) {
            unregisterReceiverQuietly(usbWatcherReceiver);
            usbWatcherReceiver = null;
        }
        unregisterPermissionReceiver();
    }

    public void release() {
        stopWatchingBoard();
        executor.shutdownNow();
    }

    private void checkAlreadyConnectedBoard() {
        if (!isWatching || isFlashing) return;
        UsbDevice device = findDevice();
        if (device != null) {
            handleDeviceAttached(device);
        }
    }

    private void cancelPendingDisconnect() {
        if (pendingDisconnectRunnable != null) {
            mainHandler.removeCallbacks(pendingDisconnectRunnable);
            pendingDisconnectRunnable = null;
        }
    }

    private void handleDeviceAttached(UsbDevice device) {
        if (!isWatching || isFlashing || isPreparingDevice) return;
        if (readyDevice != null && readyDevice.getDeviceId() == device.getDeviceId()) return;

        if (isResetting) {
            if (device.getDeviceId() == resettingDeviceId) return;
            // New device appeared after soft-reset; claim transition so polling and broadcast don't double-run
            isResetting = false;
            resettingDeviceId = -1;
        }

        cancelPendingDisconnect();
        isPreparingDevice = true;

        requestPermission(device, granted -> {
            if (!isWatching) {
                isPreparingDevice = false;
                return;
            }
            if (!granted) {
                isPreparingDevice = false;
                isResetting = false;
                resettingDeviceId = -1;
                BoardConnectionListener l = connectionListener;
                if (l != null) mainHandler.post(l::onPermissionDenied);
                return;
            }

            executor.execute(() -> {
                try {
                    Thread.sleep(150);

                    if (isBootloaderDevice(device)) {
                        lockBootloaderWithHello(device);
                        if (!isWatching) {
                            isPreparingDevice = false;
                            return;
                        }
                        isResetting = false;
                        resettingDeviceId = -1;
                        isPreparingDevice = false;
                        readyDevice = device;
                        BoardConnectionListener l = connectionListener;
                        if (l != null) {
                            mainHandler.post(() -> l.onBoardReady(device));
                        }
                    } else {
                        int oldDeviceId = device.getDeviceId();
                        resettingDeviceId = oldDeviceId;
                        isResetting = true;
                        try (CdcSession session = openCdcSession(device)) {
                            session.sendReset();
                        }
                        isPreparingDevice = false;

                        long startTime = System.currentTimeMillis();
                        while (isWatching && isResetting && (System.currentTimeMillis() - startTime < 4000)) {
                            Thread.sleep(150);
                            UsbDevice newDev = findDevice();
                            if (newDev != null && (isBootloaderDevice(newDev) || newDev.getDeviceId() != oldDeviceId)) {
                                mainHandler.post(() -> {
                                    if (isWatching && isResetting) {
                                        handleDeviceAttached(newDev);
                                    }
                                });
                                return;
                            }
                        }

                        if (isWatching && isResetting && readyDevice == null) {
                            isResetting = false;
                            resettingDeviceId = -1;
                            String visibleDevices = describeConnectedUsbDevices();
                            BoardConnectionListener l = connectionListener;
                            if (l != null) {
                                mainHandler.post(() -> l.onError(
                                        new IOException("Timed out waiting for CH552 to reboot into CDC Bootloader. Visible USB: " + visibleDevices)
                                ));
                            }
                        }
                    }
                } catch (Exception e) {
                    isPreparingDevice = false;
                    isResetting = false;
                    resettingDeviceId = -1;
                    if (!isWatching) return;

                    if (isBootloaderDevice(device)) {
                        UsbDevice fallback = findDevice();
                        if (fallback != null && !isBootloaderDevice(fallback)) {
                            mainHandler.post(() -> handleDeviceAttached(fallback));
                            return;
                        }
                    }

                    BoardConnectionListener l = connectionListener;
                    if (l != null && findDevice() != null) {
                        mainHandler.post(() -> l.onError(e));
                    }
                }
            });
        });
    }

    private void handleDeviceDetached(UsbDevice detached) {
        if (!isWatching || isFlashing || isResetting) return;

        if (readyDevice != null && detached.getDeviceId() == readyDevice.getDeviceId()) {
            cancelPendingDisconnect();
            pendingDisconnectRunnable = () -> {
                pendingDisconnectRunnable = null;
                if (!isWatching || isFlashing || isResetting) return;

                UsbDevice current = findDevice();
                if (current == null) {
                    readyDevice = null;
                    BoardConnectionListener l = connectionListener;
                    if (l != null) l.onBoardDisconnected();
                } else if (!isBootloaderDevice(current)) {
                    readyDevice = null;
                    checkAlreadyConnectedBoard();
                }
            };
            mainHandler.postDelayed(pendingDisconnectRunnable, 800);
        }
    }

    private void lockBootloaderWithHello(UsbDevice device) throws IOException {
        try (CdcSession session = openCdcSession(device)) {
            session.transceive(CMD_HELLO, (byte) 0, 0, new byte[0]);
        }
    }

    private String describeConnectedUsbDevices() {
        HashMap<String, UsbDevice> list = usbManager.getDeviceList();
        if (list.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : list.values()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(String.format("0x%04X:0x%04X(v%s)", d.getVendorId(), d.getProductId(), d.getVersion()));
        }
        return sb.toString();
    }

    public void flash(UsbDevice device, byte[] firmwareBin, FlasherCallback callback) {
        FlasherCallback safeCallback = wrapMainThread(callback);
        isFlashing = true;
        cancelPendingDisconnect();
        executor.execute(() -> {
            safeCallback.onStatus("Opening USB CDC connection...");
            try (CdcSession session = openCdcSession(device)) {

                // 1. Handshake (CMD_HELLO)
                safeCallback.onStatus("Connecting to bootloader (CMD_HELLO)...");
                byte seq = 0;
                byte[] helloResp = session.transceive(CMD_HELLO, seq++, 0, new byte[0]);
                int chipId = helloResp[4] & 0xFF;
                int version = helloResp[5] & 0xFF;
                int maxFlash = (helloResp[6] & 0xFF) | ((helloResp[7] & 0xFF) << 8);

                safeCallback.onStatus("Detected chip ID 0x" + Integer.toHexString(chipId) +
                        " (v" + version + ".0, limit " + maxFlash + " bytes)");

                // 2. Validate binary firmware & compute CRC16
                safeCallback.onStatus("Preparing binary firmware...");
                byte[] binData = prepareFirmware(firmwareBin, maxFlash);
                int totalBytes = binData.length;
                int expectedCrc = crc16Ccitt(binData);

                // 3. Unlock Flash engine (CMD_UNLOCK)
                safeCallback.onStatus("Unlocking IAP Flash engine...");
                byte[] unlockToken = new byte[]{(byte) 0x5A, (byte) 0xC3, (byte) 0x3C, (byte) 0xA5};
                byte[] unlockResp = session.transceive(CMD_UNLOCK, seq++, 0, unlockToken);
                if (unlockResp[59] != 0) {
                    throw new IOException("Bootloader rejected IAP unlock key.");
                }

                // 4. Erase previous flash partition (CMD_ERASE)
                safeCallback.onStatus("Erasing user Flash partition...");
                try {
                    byte[] eraseResp = session.transceive(CMD_ERASE, seq++, 0, new byte[0]);
                    int eraseStatus = eraseResp[59] & 0xFF;
                    if (eraseStatus != 0x00 && eraseStatus != 0xFF) {
                        safeCallback.onStatus("Flash erase status: 0x" + Integer.toHexString(eraseStatus) + ", proceeding with write...");
                    }
                } catch (Exception e) {
                    safeCallback.onStatus("Flash erase skipped (" + e.getMessage() + "), proceeding with write...");
                }

                // 5. Flash blocks (CMD_WRITE_BLOCK)
                safeCallback.onStatus("Writing firmware (" + totalBytes + " bytes)...");
                int offset = 0;
                while (offset < totalBytes) {
                    int remaining = totalBytes - offset;
                    int chunkSize = Math.min(remaining, CHUNK_SIZE);
                    byte[] chunk = new byte[chunkSize];
                    System.arraycopy(binData, offset, chunk, 0, chunkSize);

                    byte[] writeResp = session.transceive(CMD_WRITE_BLOCK, seq++, offset, chunk);
                    int status = writeResp[59];
                    if (status != 0) {
                        throw new IOException("Flash write failed at offset 0x" + Integer.toHexString(offset) +
                                " with error code 0x" + Integer.toHexString(status));
                    }

                    offset += chunkSize;
                    int percent = (int) (((double) offset / totalBytes) * 100);
                    safeCallback.onProgress(percent, offset, totalBytes);
                }

                // 6. Verify CRC (CMD_VERIFY_CRC)
                safeCallback.onStatus("Verifying written firmware integrity (CRC16)...");
                byte[] crcPayload = new byte[]{(byte) (expectedCrc & 0xFF), (byte) ((expectedCrc >> 8) & 0xFF)};
                byte[] verifyResp = session.transceive(CMD_VERIFY_CRC, seq++, totalBytes, crcPayload);
                if (verifyResp[59] != 0) {
                    int chipCrc = (verifyResp[4] & 0xFF) | ((verifyResp[5] & 0xFF) << 8);
                    throw new IOException("CRC check failed! Chip: 0x" + Integer.toHexString(chipCrc) +
                            ", Expected: 0x" + Integer.toHexString(expectedCrc));
                }

                // 7. Reboot device (CMD_REBOOT)
                safeCallback.onStatus("Rebooting device into user application...");
                try {
                    session.transceive(CMD_REBOOT, seq++, 0, new byte[0], 300);
                } catch (Exception ignored) {
                    // Detaches immediately on reboot
                }

                safeCallback.onStatus("Done! Microcontroller successfully programmed.");
                safeCallback.onSuccess();
            } catch (Exception e) {
                safeCallback.onError(e);
            } finally {
                readyDevice = null;
                isFlashing = false;
            }
        });
    }

    static byte[] prepareFirmware(byte[] rawBin, int maxFlash) throws IOException {
        if (rawBin == null || rawBin.length == 0) {
            throw new IOException("Firmware binary is empty.");
        }
        byte[] aligned = rawBin;
        if (rawBin.length % 2 != 0) {
            aligned = Arrays.copyOf(rawBin, rawBin.length + 1);
            aligned[aligned.length - 1] = (byte) 0xFF;
        }
        if (aligned.length > maxFlash) {
            throw new IllegalArgumentException("Firmware size (" + aligned.length +
                    " bytes) exceeds user flash limit (" + maxFlash + " bytes).");
        }
        return aligned;
    }

    static int crc16Ccitt(byte[] data) {
        int crc = 0xFFFF;
        for (byte bVal : data) {
            crc ^= ((bVal & 0xFF) << 8);
            for (int b = 0; b < 8; b++) {
                crc = ((crc & 0x8000) != 0) ? (((crc << 1) ^ 0x1021) & 0xFFFF) : ((crc << 1) & 0xFFFF);
            }
        }
        return crc;
    }

    private CdcSession openCdcSession(UsbDevice device) throws IOException {
        UsbDeviceConnection connection = usbManager.openDevice(device);
        if (connection == null) {
            throw new IOException("Failed to open USB CDC device connection. Ensure permissions are granted.");
        }

        UsbInterface dataInterface = null;
        UsbInterface controlInterface = null;
        boolean claimedControl = false;

        try {
            UsbEndpoint epOut = null;
            UsbEndpoint epIn = null;

            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                UsbEndpoint foundOut = null;
                UsbEndpoint foundIn = null;
                for (int j = 0; j < iface.getEndpointCount(); j++) {
                    UsbEndpoint ep = iface.getEndpoint(j);
                    if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.getDirection() == UsbConstants.USB_DIR_OUT) {
                            foundOut = ep;
                        } else if (ep.getDirection() == UsbConstants.USB_DIR_IN) {
                            foundIn = ep;
                        }
                    }
                }
                if (foundOut != null && foundIn != null) {
                    dataInterface = iface;
                    epOut = foundOut;
                    epIn = foundIn;
                    break;
                }
            }

            if (dataInterface == null || epOut == null || epIn == null) {
                throw new IOException("CDC Bulk IN/OUT endpoints not found on device.");
            }

            if (!connection.claimInterface(dataInterface, true)) {
                dataInterface = null;
                throw new IOException("Failed to claim CDC Data interface.");
            }

            if (device.getInterfaceCount() > 0 && device.getInterface(0) != dataInterface) {
                controlInterface = device.getInterface(0);
                claimedControl = connection.claimInterface(controlInterface, true);
            }

            int ctrlIndex = (controlInterface != null) ? controlInterface.getId() : dataInterface.getId();
            connection.controlTransfer(0x21, 0x22, 0x03, ctrlIndex, null, 0, 1000);

            return new CdcSession(connection, dataInterface, claimedControl ? controlInterface : null, epOut, epIn);
        } catch (Exception e) {
            if (claimedControl && controlInterface != null) {
                connection.releaseInterface(controlInterface);
            }
            if (dataInterface != null) {
                connection.releaseInterface(dataInterface);
            }
            connection.close();
            throw (e instanceof IOException) ? (IOException) e : new IOException(e);
        }
    }

    private static final class CdcSession implements AutoCloseable {
        private final UsbDeviceConnection connection;
        private final UsbInterface dataInterface;
        private final UsbInterface controlInterface;
        private final UsbEndpoint epOut;
        private final UsbEndpoint epIn;

        CdcSession(UsbDeviceConnection connection, UsbInterface dataInterface, UsbInterface controlInterface,
                   UsbEndpoint epOut, UsbEndpoint epIn) {
            this.connection = connection;
            this.dataInterface = dataInterface;
            this.controlInterface = controlInterface;
            this.epOut = epOut;
            this.epIn = epIn;
        }

        void sendReset() throws IOException {
            byte[] payload = new byte[]{MAGIC_RESET_BYTE};
            int sent = connection.bulkTransfer(epOut, payload, payload.length, 1000);
            if (sent < payload.length) {
                throw new IOException("Failed to send reset byte to CDC: transferred " + sent + " bytes.");
            }
        }

        byte[] transceive(byte cmd, byte seq, int addr, byte[] payload) throws IOException {
            return transceive(cmd, seq, addr, payload, USB_TIMEOUT_MS);
        }

        byte[] transceive(byte cmd, byte seq, int addr, byte[] payload, int timeoutMs) throws IOException {
            byte[] txPacket = new byte[64];
            txPacket[0] = cmd;
            txPacket[1] = seq;
            txPacket[2] = (byte) (addr & 0xFF);
            txPacket[3] = (byte) ((addr >> 8) & 0xFF);
            txPacket[4] = (byte) payload.length;

            System.arraycopy(payload, 0, txPacket, 5, payload.length);

            int sent = connection.bulkTransfer(epOut, txPacket, 64, timeoutMs);
            if (sent < 64) {
                throw new IOException("USB write error: sent " + sent + "/64 bytes for command 0x" + Integer.toHexString(cmd));
            }

            byte[] rxPacket = new byte[64];
            int received = connection.bulkTransfer(epIn, rxPacket, 64, timeoutMs);
            if (received < 64) {
                throw new IOException("USB read error: received " + received + "/64 bytes for command 0x" + Integer.toHexString(cmd));
            }

            return rxPacket;
        }

        @Override
        public void close() {
            if (controlInterface != null) {
                connection.releaseInterface(controlInterface);
            }
            connection.releaseInterface(dataInterface);
            connection.close();
        }
    }
}
