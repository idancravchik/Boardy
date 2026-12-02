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
 * Android USB Host library for flashing WCH CH552 microcontrollers over USB HID (Java).
 * Includes auto-detection and Auto-Reset from CDC Serial mode (0xC550) to HID Bootloader (0xC55D).
 */
public class Ch55xHidFlasher {

    public static final int VENDOR_ID = 0x1209;
    public static final int PRODUCT_ID = 0xC55D;      // USB HID Bootloader
    public static final int CDC_PRODUCT_ID = 0xC550;  // USB CDC Serial User Application

    public static final byte MAGIC_RESET_BYTE = (byte) 0xFE; // Trigger jump to 0x2C00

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
        /**
         * Called when a CH552 board is connected, switched to HID Bootloader (if needed),
         * granted USB permission, and locked in bootloader mode via CMD_HELLO.
         * Ready for manual {@link #flash(UsbDevice, byte[], FlasherCallback)}.
         */
        void onBoardReady(UsbDevice hidDevice);

        /**
         * Called when the board is physically disconnected.
         */
        void onBoardDisconnected();

        /**
         * Called when the user denies the USB permission dialog.
         */
        void onPermissionDenied();

        /**
         * Optional callback for connection/handshake errors (e.g. CDC reset timeout).
         */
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
    private volatile boolean isResettingCdc = false;
    private volatile boolean isPreparingDevice = false;
    private UsbDevice readyHidDevice = null;
    private Runnable pendingDisconnectRunnable = null;

    public Ch55xHidFlasher(Context context) {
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

    /**
     * Safely wraps callbacks so they are always delivered on Android's Main (UI) thread.
     */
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
     * Finds a connected CH552 USB device matching VID 0x1209 and the given PID.
     */
    public UsbDevice findDevice(int pid) {
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            if (device.getVendorId() == VENDOR_ID && device.getProductId() == pid) {
                return device;
            }
        }
        return null;
    }

    /**
     * Checks if permission is granted for the given USB device.
     */
    public boolean hasPermission(UsbDevice device) {
        return usbManager.hasPermission(device);
    }
    /**
     * Requests USB permission from the user for the given device.
     */
    public void requestPermission(UsbDevice device, PermissionCallback callback) {
        if (hasPermission(device)) {
            callback.onPermissionResult(true);
            return;
        }

        Intent intent = new Intent(ACTION_USB_PERMISSION);
        intent.setPackage(context.getPackageName());

        int flags = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent permissionIntent = PendingIntent.getBroadcast(
                context,
                0,
                intent,
                flags
        );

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
    /**
     * Starts watching for a CH552 board (either already connected or plugged in later).
     * Automatically handles CDC (0xC550) -> HID (0xC55D) reset, requests USB permission,
     * and sends CMD_HELLO to lock the board in bootloader mode (cancelling the 4s timeout).
     * Call {@link #stopWatchingBoard()} in Activity.onDestroy() to avoid leaks.
     */
    public void startWatchingBoard(BoardConnectionListener listener) {
        stopWatchingBoard();
        if (listener == null) return;

        this.connectionListener = listener;
        this.isWatching = true;
        this.isResettingCdc = false;
        this.isPreparingDevice = false;
        this.readyHidDevice = null;

        usbWatcherReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                if (!isWatching || intent == null) return;
                String action = intent.getAction();
                UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (dev == null || dev.getVendorId() != VENDOR_ID) return;

                int pid = dev.getProductId();
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    if (pid == PRODUCT_ID) {
                        handleHidDeviceAttached(dev);
                    } else if (pid == CDC_PRODUCT_ID) {
                        handleCdcDeviceAttached(dev);
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    if (pid == PRODUCT_ID || pid == CDC_PRODUCT_ID) {
                        handleDeviceDetached(dev);
                    }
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

        // Check if a CH552 board is already plugged in
        checkAlreadyConnectedBoard();
    }

    /**
     * Stops watching for USB board attach/detach events and releases the receiver.
     */
    public void stopWatchingBoard() {
        isWatching = false;
        isResettingCdc = false;
        isPreparingDevice = false;
        readyHidDevice = null;
        connectionListener = null;

        if (pendingDisconnectRunnable != null) {
            mainHandler.removeCallbacks(pendingDisconnectRunnable);
            pendingDisconnectRunnable = null;
        }

        if (usbWatcherReceiver != null) {
            unregisterReceiverQuietly(usbWatcherReceiver);
            usbWatcherReceiver = null;
        }
        unregisterPermissionReceiver();
    }

    /**
     * Stops watching for USB events, unregisters any pending receivers, and shuts down the background executor.
     * Call in Activity.onDestroy(). Do not reuse this instance after calling release().
     */
    public void release() {
        stopWatchingBoard();
        executor.shutdownNow();
    }
    private void checkAlreadyConnectedBoard() {
        if (!isWatching || isFlashing) return;

        UsbDevice hidDevice = findDevice(PRODUCT_ID);
        if (hidDevice != null) {
            handleHidDeviceAttached(hidDevice);
            return;
        }

        UsbDevice cdcDevice = findDevice(CDC_PRODUCT_ID);
        if (cdcDevice != null) {
            handleCdcDeviceAttached(cdcDevice);
        }
    }
    private void cancelPendingDisconnect() {
        if (pendingDisconnectRunnable != null) {
            mainHandler.removeCallbacks(pendingDisconnectRunnable);
            pendingDisconnectRunnable = null;
        }
    }
    private void handleHidDeviceAttached(UsbDevice hidDevice) {
        if (!isWatching || isFlashing || isPreparingDevice) return;
        if (readyHidDevice != null && readyHidDevice.getDeviceId() == hidDevice.getDeviceId()) return;

        cancelPendingDisconnect();
        isPreparingDevice = true;

        requestPermission(hidDevice, granted -> {
            if (!isWatching) {
                isPreparingDevice = false;
                return;
            }
            if (!granted) {
                isPreparingDevice = false;
                isResettingCdc = false;
                BoardConnectionListener l = connectionListener;
                if (l != null) mainHandler.post(l::onPermissionDenied);
                return;
            }

            // Send CMD_HELLO on background thread to lock the bootloader (cancels 4s timeout)
            executor.execute(() -> {
                try {
                    Thread.sleep(150); // Brief settle time for Android USB stack
                    lockBootloaderWithHello(hidDevice);

                    if (!isWatching) {
                        isPreparingDevice = false;
                        return;
                    }

                    isResettingCdc = false;
                    isPreparingDevice = false;
                    readyHidDevice = hidDevice;
                    BoardConnectionListener l = connectionListener;
                    if (l != null) {
                        mainHandler.post(() -> l.onBoardReady(hidDevice));
                    }
                } catch (Exception e) {
                    isPreparingDevice = false;
                    isResettingCdc = false;
                    if (!isWatching) return;

                    // If bootloader timed out during permission dialog and jumped to CDC, catch it automatically
                    UsbDevice cdcFallback = findDevice(CDC_PRODUCT_ID);
                    if (cdcFallback != null) {
                        mainHandler.post(() -> handleCdcDeviceAttached(cdcFallback));
                        return;
                    }

                    BoardConnectionListener l = connectionListener;
                    if (l != null && findDevice(PRODUCT_ID) != null) {
                        mainHandler.post(() -> l.onError(e));
                    }
                }
            });
        });
    }
    private void handleCdcDeviceAttached(UsbDevice cdcDevice) {
        if (!isWatching || isFlashing || isPreparingDevice || isResettingCdc) return;

        cancelPendingDisconnect();
        isPreparingDevice = true;

        requestPermission(cdcDevice, granted -> {
            if (!isWatching) {
                isPreparingDevice = false;
                return;
            }
            if (!granted) {
                isPreparingDevice = false;
                BoardConnectionListener l = connectionListener;
                if (l != null) mainHandler.post(l::onPermissionDenied);
                return;
            }

            isResettingCdc = true;
            executor.execute(() -> {
                try {
                    sendCdcReset(cdcDevice);
                    isPreparingDevice = false;

                    // Wait up to 4s for HID Bootloader (0xC55D) to appear
                    long startTime = System.currentTimeMillis();
                    while (isWatching && isResettingCdc && (System.currentTimeMillis() - startTime < 4000)) {
                        Thread.sleep(150);
                        UsbDevice newHid = findDevice(PRODUCT_ID);
                        if (newHid != null) {
                            mainHandler.post(() -> handleHidDeviceAttached(newHid));
                            return;
                        }
                    }

                    if (isWatching && isResettingCdc && readyHidDevice == null) {
                        isResettingCdc = false;
                        String visibleDevices = describeConnectedUsbDevices();
                        BoardConnectionListener l = connectionListener;
                        if (l != null) {
                            mainHandler.post(() -> l.onError(
                                    new IOException("Timed out waiting for CH552 to reboot into HID Bootloader. Visible USB: " + visibleDevices)
                            ));
                        }
                    }
                } catch (Exception e) {
                    isPreparingDevice = false;
                    isResettingCdc = false;
                    BoardConnectionListener l = connectionListener;
                    if (isWatching && l != null) {
                        mainHandler.post(() -> l.onError(e));
                    }
                }
            });
        });
    }
    private void handleDeviceDetached(UsbDevice detached) {
        if (!isWatching || isFlashing || isResettingCdc) return;

        if (readyHidDevice != null && detached.getDeviceId() == readyHidDevice.getDeviceId()) {
            cancelPendingDisconnect();
            pendingDisconnectRunnable = () -> {
                pendingDisconnectRunnable = null;
                if (!isWatching || isFlashing || isResettingCdc) return;

                if (findDevice(PRODUCT_ID) == null && findDevice(CDC_PRODUCT_ID) == null) {
                    readyHidDevice = null;
                    BoardConnectionListener l = connectionListener;
                    if (l != null) l.onBoardDisconnected();
                } else if (findDevice(PRODUCT_ID) == null) {
                    // Board rebooted into CDC; re-trigger reset flow
                    readyHidDevice = null;
                    checkAlreadyConnectedBoard();
                }
            };
            mainHandler.postDelayed(pendingDisconnectRunnable, 800);
        }
    }

    /**
     * Sends CMD_HELLO to the HID bootloader to confirm readiness and cancel its 4-second auto-jump timeout.
     */
    private void lockBootloaderWithHello(UsbDevice device) throws IOException {
        try (HidSession session = openHidSession(device)) {
            session.transceive(CMD_HELLO, (byte) 0, 0, new byte[0]);
        }
    }
    /**
     * Sends the magic reset byte to a connected CH552 CDC Serial device,
     * commanding it to disconnect USB and jump to the HID Bootloader at 0x2C00.
     */
    public void sendCdcReset(UsbDevice cdcDevice) throws IOException {
        UsbDeviceConnection conn = usbManager.openDevice(cdcDevice);
        if (conn == null) {
            throw new IOException("Failed to open connection to CDC Serial device. Ensure permissions are granted.");
        }

        try {
            UsbEndpoint epOut = null;
            UsbInterface targetInterface = null;

            // Search for bulk OUT endpoint across all interfaces
            for (int i = 0; i < cdcDevice.getInterfaceCount(); i++) {
                UsbInterface iface = cdcDevice.getInterface(i);
                for (int j = 0; j < iface.getEndpointCount(); j++) {
                    UsbEndpoint ep = iface.getEndpoint(j);
                    if (ep.getDirection() == UsbConstants.USB_DIR_OUT &&
                            ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        epOut = ep;
                        targetInterface = iface;
                        break;
                    }
                }
                if (epOut != null) break;
            }

            if (epOut == null || targetInterface == null) {
                throw new IOException("CDC Bulk OUT endpoint not found on device.");
            }

            if (!conn.claimInterface(targetInterface, true)) {
                throw new IOException("Failed to claim CDC interface " + targetInterface.getId());
            }

            // Also claim CDC Control interface (0) if separate, so SET_CONTROL_LINE_STATE succeeds on Android
            UsbInterface controlInterface = (cdcDevice.getInterfaceCount() > 0 && cdcDevice.getInterface(0) != targetInterface)
                    ? cdcDevice.getInterface(0)
                    : null;
            boolean claimedControl = controlInterface != null && conn.claimInterface(controlInterface, true);

            try {
                // Assert DTR/RTS (CDC Set_Control_Line_State request 0x22, value 0x03)
                int ctrlIndex = controlInterface != null ? controlInterface.getId() : targetInterface.getId();
                conn.controlTransfer(0x21, 0x22, 0x03, ctrlIndex, null, 0, 1000);

                // Send the magic reset byte (0xFE)
                byte[] payload = new byte[]{MAGIC_RESET_BYTE};
                int sent = conn.bulkTransfer(epOut, payload, payload.length, 1000);
                if (sent < payload.length) {
                    throw new IOException("Failed to send reset byte to CDC: transferred " + sent + " bytes.");
                }
            } finally {
                if (claimedControl) {
                    conn.releaseInterface(controlInterface);
                }
                conn.releaseInterface(targetInterface);
            }
        } finally {
            conn.close();
        }
    }
    private String describeConnectedUsbDevices() {
        HashMap<String, UsbDevice> list = usbManager.getDeviceList();
        if (list.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : list.values()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(String.format("0x%04X:0x%04X", d.getVendorId(), d.getProductId()));
        }
        return sb.toString();
    }
    /**
     * Asynchronously flashes a raw binary firmware image to the connected CH552 device.
     * All callbacks are safely delivered on Android's Main (UI) thread.
     */
    public void flash(UsbDevice device, byte[] firmwareBin, FlasherCallback callback) {
        FlasherCallback safeCallback = wrapMainThread(callback);
        isFlashing = true;
        cancelPendingDisconnect();
        executor.execute(() -> {
            safeCallback.onStatus("Opening USB device connection...");
            try (HidSession session = openHidSession(device)) {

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
                readyHidDevice = null;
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

    private HidSession openHidSession(UsbDevice device) throws IOException {
        UsbDeviceConnection connection = usbManager.openDevice(device);
        if (connection == null) {
            throw new IOException("Failed to open USB HID device connection. Ensure permissions are granted.");
        }
        UsbInterface usbInterface = null;
        try {
            usbInterface = device.getInterface(0);
            if (!connection.claimInterface(usbInterface, true)) {
                usbInterface = null;
                throw new IOException("Failed to claim USB HID interface 0.");
            }
            UsbEndpoint epOut = null;
            UsbEndpoint epIn = null;
            for (int i = 0; i < usbInterface.getEndpointCount(); i++) {
                UsbEndpoint ep = usbInterface.getEndpoint(i);
                if (ep.getDirection() == UsbConstants.USB_DIR_OUT) {
                    epOut = ep;
                } else if (ep.getDirection() == UsbConstants.USB_DIR_IN) {
                    epIn = ep;
                }
            }
            if (epOut == null || epIn == null) {
                throw new IOException("Required USB HID endpoints (IN/OUT) not found on device interface.");
            }
            return new HidSession(connection, usbInterface, epOut, epIn);
        } catch (Exception e) {
            if (usbInterface != null) {
                connection.releaseInterface(usbInterface);
            }
            connection.close();
            throw (e instanceof IOException) ? (IOException) e : new IOException(e);
        }
    }

    private static final class HidSession implements AutoCloseable {
        private final UsbDeviceConnection connection;
        private final UsbInterface usbInterface;
        private final UsbEndpoint epOut;
        private final UsbEndpoint epIn;

        HidSession(UsbDeviceConnection connection, UsbInterface usbInterface, UsbEndpoint epOut, UsbEndpoint epIn) {
            this.connection = connection;
            this.usbInterface = usbInterface;
            this.epOut = epOut;
            this.epIn = epIn;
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
            connection.releaseInterface(usbInterface);
            connection.close();
        }
    }
}
