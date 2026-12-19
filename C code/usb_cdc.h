#ifndef __USB_CDC_H__
#define __USB_CDC_H__

#include <stdint.h>
#include "ch552.h"

#define CDC_PACKET_SIZE 64
#define VENDOR_ID 0x1209
#define PRODUCT_ID 0xC550

void USB_Init(void);
void USB_Process(void);
uint8_t USB_Available(void);
__xdata uint8_t *USB_GetRxBuffer(void);
uint8_t USB_GetRxLen(void);
void USB_ReleaseRx(void);
void USB_SendPacket(const __xdata uint8_t *buf, uint8_t len);
uint8_t USB_IsTxBusy(void);
void USB_Shutdown(void);

#endif // __USB_CDC_H__
