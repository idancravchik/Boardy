#include "usb_cdc.h"
#include "ch552.h"
#include "ch552_usb.h"

#define CDC_SET_LINE_CODING        0x20
#define CDC_GET_LINE_CODING        0x21
#define CDC_SET_CONTROL_LINE_STATE 0x22

// USB RAM DMA buffers (XRAM 0x0000..0x00FF; linker XSEG starts at 0x0100)
__xdata __at(0x0000) uint8_t Ep0Buffer[64];
__xdata __at(0x0040) uint8_t Ep1Buffer[64];
__xdata __at(0x0080) uint8_t Ep2Buffer[128]; // [0..63]=OUT RX, [64..127]=IN TX

static volatile uint8_t rx_ready = 0;
static volatile uint8_t rx_len = 0;
static volatile uint8_t tx_busy = 0;
static uint8_t usb_dev_addr = 0;
static uint8_t usb_config = 0;
static uint8_t ep0_out_req = 0;

// Default 115200 8N1
static uint8_t line_coding[7] = {0x00, 0xC2, 0x01, 0x00, 0x00, 0x00, 0x08};

static const __code uint8_t DevDesc[] = {
    0x12,       // bLength
    0x01,       // bDescriptorType (Device)
    0x10, 0x01, // bcdUSB 1.10
    0xEF,       // bDeviceClass (Miscellaneous)
    0x02,       // bDeviceSubClass (Common)
    0x01,       // bDeviceProtocol (IAD)
    0x40,       // bMaxPacketSize0 (64 bytes)
    0x09, 0x12, // idVendor (0x1209)
    0x50, 0xC5, // idProduct (0xC550)
    0x00, 0x02, // bcdDevice 2.00 (Bootloader mode marker)
    0x01,       // iManufacturer
    0x02,       // iProduct
    0x03,       // iSerialNumber
    0x01        // bNumConfigurations
};

static const __code uint8_t CfgDesc[] = {
    // Configuration Descriptor (9 bytes)
    0x09,       // bLength
    0x02,       // bDescriptorType (Configuration)
    0x46, 0x00, // wTotalLength (70 bytes)
    0x02,       // bNumInterfaces
    0x01,       // bConfigurationValue
    0x00,       // iConfiguration
    0x80,       // bmAttributes (Bus Powered)
    0x64,       // bMaxPower (200 mA)

    // Interface Association Descriptor (8 bytes)
    0x08,       // bLength
    0x0B,       // bDescriptorType (IAD)
    0x00,       // bFirstInterface
    0x02,       // bInterfaceCount
    0x02,       // bFunctionClass (CDC)
    0x02,       // bFunctionSubClass (ACM)
    0x01,       // bFunctionProtocol (AT Commands)
    0x04,       // iFunction

    // Interface 0: CDC Communication Control (9 bytes)
    0x09,       // bLength
    0x04,       // bDescriptorType (Interface)
    0x00,       // bInterfaceNumber
    0x00,       // bAlternateSetting
    0x01,       // bNumEndpoints (EP1 IN)
    0x02,       // bInterfaceClass (CDC)
    0x02,       // bInterfaceSubClass (ACM)
    0x01,       // bInterfaceProtocol (AT Commands)
    0x04,       // iInterface

    // CDC Header Functional Descriptor (5 bytes)
    0x05,       // bLength
    0x24,       // bDescriptorType (CS_INTERFACE)
    0x00,       // bDescriptorSubtype (Header)
    0x10, 0x01, // bcdCDC 1.10

    // CDC ACM Functional Descriptor (4 bytes)
    0x04,       // bLength
    0x24,       // bDescriptorType (CS_INTERFACE)
    0x02,       // bDescriptorSubtype (ACM)
    0x02,       // bmCapabilities (Line Coding + Control Line State)

    // CDC Union Functional Descriptor (5 bytes)
    0x05,       // bLength
    0x24,       // bDescriptorType (CS_INTERFACE)
    0x06,       // bDescriptorSubtype (Union)
    0x00,       // bControlInterface (0)
    0x01,       // bSubordinateInterface0 (1)

    // Endpoint 1 IN: Interrupt Notification (7 bytes)
    0x07,       // bLength
    0x05,       // bDescriptorType (Endpoint)
    0x81,       // bEndpointAddress (EP1 IN)
    0x03,       // bmAttributes (Interrupt)
    0x08, 0x00, // wMaxPacketSize (8)
    0x40,       // bInterval (64 ms)

    // Interface 1: CDC Data (9 bytes)
    0x09,       // bLength
    0x04,       // bDescriptorType (Interface)
    0x01,       // bInterfaceNumber
    0x00,       // bAlternateSetting
    0x02,       // bNumEndpoints (EP2 OUT, EP2 IN)
    0x0A,       // bInterfaceClass (CDC Data)
    0x00,       // bInterfaceSubClass
    0x00,       // bInterfaceProtocol
    0x04,       // iInterface

    // Endpoint 2 OUT: Bulk Data (7 bytes)
    0x07,       // bLength
    0x05,       // bDescriptorType (Endpoint)
    0x02,       // bEndpointAddress (EP2 OUT)
    0x02,       // bmAttributes (Bulk)
    0x40, 0x00, // wMaxPacketSize (64)
    0x00,       // bInterval

    // Endpoint 2 IN: Bulk Data (7 bytes)
    0x07,       // bLength
    0x05,       // bDescriptorType (Endpoint)
    0x82,       // bEndpointAddress (EP2 IN)
    0x02,       // bmAttributes (Bulk)
    0x40, 0x00, // wMaxPacketSize (64)
    0x00        // bInterval
};

static const __code uint8_t Str0Desc[] = {0x04, 0x03, 0x09, 0x04};
static const __code uint8_t Str1Desc[] = {
    0x0E, 0x03,
    'D', 0, 'e', 0, 'q', 0, 'i', 0, 'n', 0, 'g', 0
};
static const __code uint8_t Str2Desc[] = {
    0x20, 0x03,
    'i', 0, 'd', 0, 'a', 0, 'n', 0, '\'', 0, 's', 0, ' ', 0,
    'D', 0, 'e', 0, 'v', 0, 'B', 0, 'o', 0, 'a', 0, 'r', 0, 'd', 0
};
static const __code uint8_t Str3Desc[] = {
    0x0C, 0x03,
    'C', 0, 'H', 0, '5', 0, '5', 0, 'x', 0
};
static const __code uint8_t Str4Desc[] = {
    0x16, 0x03,
    'C', 0, 'D', 0, 'C', 0, ' ', 0,
    'S', 0, 'e', 0, 'r', 0, 'i', 0, 'a', 0, 'l', 0
};

static __code const uint8_t *setup_tx_ptr = 0;
static uint16_t setup_tx_len = 0;

static void Ep0_LoadChunk(uint8_t send_len) {
    if (setup_tx_ptr) {
        for (uint8_t i = 0; i < send_len; i++) {
            Ep0Buffer[i] = *setup_tx_ptr++;
        }
    }
    setup_tx_len -= send_len;
    UEP0_T_LEN = send_len;
}

void USB_Init(void) {
    SAFE_MOD = 0x55;
    SAFE_MOD = 0xAA;
    CLOCK_CFG = 0x86; // 24MHz internal clock
    SAFE_MOD = 0x00;

    USB_CTRL = bUC_RESET_SIE | bUC_CLR_ALL;
    USB_CTRL = 0x00;

    UEP0_DMA_L = (uint8_t)((uint16_t)Ep0Buffer & 0xFF);
    UEP0_DMA_H = (uint8_t)(((uint16_t)Ep0Buffer >> 8) & 0xFF);

    UEP1_DMA_L = (uint8_t)((uint16_t)Ep1Buffer & 0xFF);
    UEP1_DMA_H = (uint8_t)(((uint16_t)Ep1Buffer >> 8) & 0xFF);

    UEP2_DMA_L = (uint8_t)((uint16_t)Ep2Buffer & 0xFF);
    UEP2_DMA_H = (uint8_t)(((uint16_t)Ep2Buffer >> 8) & 0xFF);

    UEP4_1_MOD = bUEP1_TX_EN;
    UEP2_3_MOD = bUEP2_RX_EN | bUEP2_TX_EN;

    UEP0_CTRL = UEP_R_RES_ACK | UEP_T_RES_NAK;
    UEP1_CTRL = bUEP_AUTO_TOG | UEP_T_RES_NAK;
    UEP2_CTRL = bUEP_AUTO_TOG | UEP_T_RES_NAK | UEP_R_RES_ACK;

    UEP1_T_LEN = 0;
    UEP2_T_LEN = 0;

    USB_CTRL = bUC_DEV_PU_EN | bUC_INT_BUSY | bUC_DMA_EN;
    UDEV_CTRL = bUD_PD_DIS | bUD_PORT_EN;
    USB_DEV_AD = 0x00;

    rx_ready = 0;
    rx_len = 0;
    tx_busy = 0;
    usb_dev_addr = 0;
    usb_config = 0;
    ep0_out_req = 0;
}

static void Handle_EP0_Setup(void) {
    uint8_t req_type = Ep0Buffer[0];
    uint8_t req = Ep0Buffer[1];
    uint16_t value = Ep0Buffer[2] | ((uint16_t)Ep0Buffer[3] << 8);
    uint16_t length = Ep0Buffer[6] | ((uint16_t)Ep0Buffer[7] << 8);

    setup_tx_ptr = 0;
    setup_tx_len = 0;
    ep0_out_req = 0;

    if ((req_type & USB_REQ_TYP_MASK) == USB_REQ_TYP_STANDARD) {
        switch (req) {
            case USB_GET_DESCRIPTOR:
                switch (Ep0Buffer[3]) {
                    case 0x01:
                        setup_tx_ptr = DevDesc;
                        setup_tx_len = sizeof(DevDesc);
                        break;
                    case 0x02:
                        setup_tx_ptr = CfgDesc;
                        setup_tx_len = sizeof(CfgDesc);
                        break;
                    case 0x03:
                        switch (Ep0Buffer[2]) {
                            case 0:
                                setup_tx_ptr = Str0Desc;
                                setup_tx_len = sizeof(Str0Desc);
                                break;
                            case 1:
                                setup_tx_ptr = Str1Desc;
                                setup_tx_len = sizeof(Str1Desc);
                                break;
                            case 2:
                                setup_tx_ptr = Str2Desc;
                                setup_tx_len = sizeof(Str2Desc);
                                break;
                            case 3:
                                setup_tx_ptr = Str3Desc;
                                setup_tx_len = sizeof(Str3Desc);
                                break;
                            case 4:
                                setup_tx_ptr = Str4Desc;
                                setup_tx_len = sizeof(Str4Desc);
                                break;
                        }
                        break;
                }
                break;

            case USB_SET_ADDRESS:
                usb_dev_addr = (uint8_t)value;
                break;

            case USB_SET_CONFIGURATION:
                usb_config = (uint8_t)value;
                break;

            case USB_GET_CONFIGURATION:
                Ep0Buffer[0] = usb_config;
                setup_tx_len = 1;
                break;

            case USB_GET_STATUS:
                Ep0Buffer[0] = 0x00;
                Ep0Buffer[1] = 0x00;
                setup_tx_len = 2;
                break;
        }
    } else if ((req_type & USB_REQ_TYP_MASK) == USB_REQ_TYP_CLASS) {
        switch (req) {
            case CDC_SET_LINE_CODING:
                // Host sends 7 bytes in the EP0 OUT Data stage
                ep0_out_req = CDC_SET_LINE_CODING;
                UEP0_T_LEN = 0;
                UEP0_CTRL = bUEP_R_TOG | bUEP_T_TOG | UEP_R_RES_ACK | UEP_T_RES_NAK;
                return;

            case CDC_GET_LINE_CODING:
                {
                    uint8_t copy_len = (length < 7) ? (uint8_t)length : 7;
                    for (uint8_t i = 0; i < copy_len; i++) {
                        Ep0Buffer[i] = line_coding[i];
                    }
                    setup_tx_len = copy_len;
                }
                break;

            case CDC_SET_CONTROL_LINE_STATE:
                break;
        }
    }

    if (setup_tx_len > length) {
        setup_tx_len = length;
    }

    uint8_t send_len = (setup_tx_len > 64) ? 64 : (uint8_t)setup_tx_len;
    Ep0_LoadChunk(send_len);
    UEP0_CTRL = bUEP_R_TOG | bUEP_T_TOG | UEP_T_RES_ACK | UEP_R_RES_ACK;
}

void USB_Process(void) {
    if (UIF_BUS_RST) {
        USB_DEV_AD = 0x00;
        UEP0_CTRL = UEP_R_RES_ACK | UEP_T_RES_NAK;
        UEP1_CTRL = bUEP_AUTO_TOG | UEP_T_RES_NAK;
        UEP2_CTRL = bUEP_AUTO_TOG | UEP_T_RES_NAK | UEP_R_RES_ACK;
        UEP1_T_LEN = 0;
        UEP2_T_LEN = 0;
        UIF_BUS_RST = 0;
        rx_ready = 0;
        rx_len = 0;
        tx_busy = 0;
        ep0_out_req = 0;
        usb_dev_addr = 0;
        usb_config = 0;
        return;
    }

    if (UIF_TRANSFER) {
        uint8_t token = USB_INT_ST & MASK_UIS_TOKEN;
        uint8_t endp = USB_INT_ST & MASK_UIS_ENDP;

        if (endp == 0) {
            if (token == UIS_TOKEN_SETUP) {
                Handle_EP0_Setup();
            } else if (token == UIS_TOKEN_IN) {
                if (usb_dev_addr != 0 && USB_DEV_AD == 0) {
                    USB_DEV_AD = usb_dev_addr;
                }
                if (setup_tx_len > 0) {
                    uint8_t send_len = (setup_tx_len > 64) ? 64 : (uint8_t)setup_tx_len;
                    Ep0_LoadChunk(send_len);
                    UEP0_CTRL ^= bUEP_T_TOG;
                    UEP0_CTRL = (UEP0_CTRL & ~MASK_UEP_T_RES) | UEP_T_RES_ACK;
                } else {
                    UEP0_T_LEN = 0;
                    UEP0_CTRL = UEP_R_RES_ACK | UEP_T_RES_NAK;
                }
            } else if (token == UIS_TOKEN_OUT) {
                if (ep0_out_req == CDC_SET_LINE_CODING) {
                    if (USB_RX_LEN >= 7) {
                        for (uint8_t i = 0; i < 7; i++) {
                            line_coding[i] = Ep0Buffer[i];
                        }
                    }
                    ep0_out_req = 0;
                    UEP0_T_LEN = 0;
                    UEP0_CTRL = bUEP_R_TOG | bUEP_T_TOG | UEP_T_RES_ACK | UEP_R_RES_ACK;
                } else {
                    UEP0_CTRL = UEP_R_RES_ACK | UEP_T_RES_NAK;
                }
            }
        } else if (endp == 1) {
            if (token == UIS_TOKEN_IN) {
                UEP1_T_LEN = 0;
                UEP1_CTRL = (UEP1_CTRL & ~MASK_UEP_T_RES) | UEP_T_RES_NAK;
            }
        } else if (endp == 2) {
            if (token == UIS_TOKEN_OUT) {
                if (U_TOG_OK) {
                    rx_len = USB_RX_LEN;
                    rx_ready = 1;
                    UEP2_CTRL = (UEP2_CTRL & ~MASK_UEP_R_RES) | UEP_R_RES_NAK;
                }
            } else if (token == UIS_TOKEN_IN) {
                UEP2_T_LEN = 0;
                UEP2_CTRL = (UEP2_CTRL & ~MASK_UEP_T_RES) | UEP_T_RES_NAK;
                tx_busy = 0;
            }
        }

        UIF_TRANSFER = 0;
    }
}

uint8_t USB_Available(void) {
    return rx_ready;
}

__xdata uint8_t *USB_GetRxBuffer(void) {
    return &Ep2Buffer[0];
}

uint8_t USB_GetRxLen(void) {
    return rx_len;
}

void USB_ReleaseRx(void) {
    rx_ready = 0;
    rx_len = 0;
    UEP2_CTRL = (UEP2_CTRL & ~MASK_UEP_R_RES) | UEP_R_RES_ACK;
}

void USB_SendPacket(const __xdata uint8_t *buf, uint8_t len) {
    uint16_t guard = 50000U;
    while (tx_busy && guard--) {
        USB_Process();
    }
    for (uint8_t i = 0; i < len; i++) {
        Ep2Buffer[64 + i] = buf[i];
    }
    tx_busy = 1;
    UEP2_T_LEN = len;
    UEP2_CTRL = (UEP2_CTRL & ~MASK_UEP_T_RES) | UEP_T_RES_ACK;
}

uint8_t USB_IsTxBusy(void) {
    return tx_busy;
}

void USB_Shutdown(void) {
    USB_CTRL = 0x00;
    UDEV_CTRL = 0x00;
}
