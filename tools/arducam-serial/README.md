# Arducam USB serial naming (A / B)

Both OV9782s currently report the same USB iSerial (`UC852`). PhotonVision therefore cannot tell a spare camera from another unit by serial until that EEPROM name is rewritten.

The official writer is Windows-only ([Serial Number Tool](https://docs.arducam.com/UVC-Camera/UVC-Camera-Configuration-Guide/)):

1. Unplug **one** camera from the Jetson and plug it into this Windows PC.
2. Run `official/ArducamUVCSerialNumber_*/ArducamUVCSerialNumber.exe`.
3. Read, set Serial Number to `A` (or `B`), Write, unplug.
4. Repeat for the other camera.
5. Plug both back into the Jetson. PhotonVision kit names `A` / `B` will follow those USB serials.

USB 2.0 OV9782 uses the **Legacy / Serial Number Tool**, not the USB 3 UVC Config Tool.

On the Jetson, PhotonVision already has nickname + physical kit name:

| USB port | `/dev` | PhotonVision name |
| --- | --- | --- |
| `usb-0:2.2` | video0 | A |
| `usb-0:2.3` | video2 | B |
