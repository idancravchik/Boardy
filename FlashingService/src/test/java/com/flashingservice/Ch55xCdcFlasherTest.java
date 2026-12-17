package com.flashingservice;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.*;

public class Ch55xCdcFlasherTest {

    @Test
    public void testPrepareFirmwareAlignsOddLengthWith0xFF() throws IOException {
        byte[] prepared = Ch55xCdcFlasher.prepareFirmware(new byte[]{0x01, 0x02, 0x03}, 11264);
        assertArrayEquals(new byte[]{0x01, 0x02, 0x03, (byte) 0xFF}, prepared);
    }

    @Test(expected = IOException.class)
    public void testPrepareFirmwareRejectsEmpty() throws IOException {
        Ch55xCdcFlasher.prepareFirmware(new byte[0], 11264);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testPrepareFirmwareRejectsOversized() throws IOException {
        Ch55xCdcFlasher.prepareFirmware(new byte[11266], 11264);
    }

    @Test
    public void testCrc16Ccitt() {
        // Standard CRC-16/CCITT-FALSE check value for ASCII "123456789" is 0x29B1
        int crc = Ch55xCdcFlasher.crc16Ccitt("123456789".getBytes());
        assertEquals(0x29B1, crc);
    }

    @Test
    public void testIsBootloaderVersion() {
        assertTrue(Ch55xCdcFlasher.isBootloaderVersion("2.0"));
        assertTrue(Ch55xCdcFlasher.isBootloaderVersion("2.00"));
        assertFalse(Ch55xCdcFlasher.isBootloaderVersion("1.01"));
        assertFalse(Ch55xCdcFlasher.isBootloaderVersion("1.0"));
        assertFalse(Ch55xCdcFlasher.isBootloaderVersion(null));
        assertFalse(Ch55xCdcFlasher.isBootloaderVersion(""));
    }
}
