# Getting Started
Shutterlink uses a similar connection process to the official Panasonic app, however you may no longer have access to the original manual that came with your camera.
Panasonic actually provides free copies of most manuals, but for convenience I've created this guide.

Shutterlink supports three different connection methods: remote view, remote shutter and background connection.
* Remote view allows you to see and download the images stored on the camera.
* Remote shutter shows the camera's live view on your phone and lets you release the shutter and zoom.
* Background connection allows you to use the auto-send functionality of the  
camera to download images as you take them. You can optinally choose to send  
lower-quality images for sharing on social media.
---
## View and download stored images
Start by opening the menu on your camera. Navigate to the Wi-Fi sub-menu.

<img src="menu-screenshots/main-menu.jpg" width="400">

Your screen should look like this:

<img src="menu-screenshots/wifi-menu.jpg" width="400">

Open "Wi-Fi Function" and choose "New Connection" (even if you've already tried Panasonic's official app, a new connection is probably still required)

<img src="menu-screenshots/new-connection.jpg" width="400">

Choose "Remote Shooting and View"

<img src="menu-screenshots/remote-view.jpg" width="400">

The camera will prompt you to connect to its WiFi network with a screen like this one. Once you see this screen, you can continue this guide on your phone.

<img src="menu-screenshots/please-connect.jpg" width="400">

Open the Shutterlink app. You'll immediately be prompted to select a Wifi network to join. Connect to the camera's network and click "Done." If you accidentally close this box or don't see the camera's network, please connect to it from your phone settings instead. On many devices, you may need to choose "Stay connected" on your phone after connecting to the camera since the hotspot doesn't have internet access.

<img src="menu-screenshots/app-connect.png" width="400">

The camera screen should change to one that looks like this:

<img src="menu-screenshots/device-connected.jpg" width="400">

On your phone, select "Download Images from Camera" and click "Connect".

<img src="menu-screenshots/mode-select.png" width="400">

At this point, the camera should briefly flash "Under remote control" and image thumbnails will appear on the screen.

The camera is now connected. The menu offers two things:
* **Preview** opens the thumbnail grid. Tap a picture to open it full screen: the app fetches a temporary, smaller copy and shows when it was taken, the original's size and, where the camera supplies them, the camera settings (exposure, aperture, ISO, focal length) and dimensions. Press "Download" there to save the original to your gallery (in a folder named after the camera model under `DCIM`), or "Close" to go back. Long-press a thumbnail to download it right away without previewing.
* **Batch transfer** lets you pick a day in the calendar and press "Download pictures from <date>". The app counts the pictures from that day and asks you to confirm; pictures already on your phone are skipped. "Today" and "Last 2, 3 or 7 days" are shortcuts below the calendar. You can cancel a running batch with the Cancel button or the Back gesture.

Back returns to the previous screen: from the picture grid to the menu, from the menu to the connection choice, and from there it closes the app.

While this mode is on, Shutterlink runs as a foreground service and shows a notification ("Connected to camera", or the progress of a batch). That keeps the connection and a running batch going when you switch apps or the phone's screen turns off. Android asks once for permission to show notifications; the app works without it, you just won't see the notification. If the camera or its Wi-Fi drops, for example because the camera went to sleep, the app reconnects by itself once the phone is back on the camera's Wi-Fi. Use the Stop button in the notification, or Back to the connection choice, to end the service.

## Quick shutter release
In the image download mode, you can press either the volume up or volume down button to trigger a shutter release. For a proper remote with live view, use the remote shutter mode below.

---
## Remote shutter and live view
Connect exactly as for viewing stored images: on the camera choose "New Connection" and "Remote Shooting and View", then join the camera's Wi-Fi from the phone. In Shutterlink choose "Remote Shutter" and click "Connect". The camera is switched to recording mode.

The Remote screen shows:
* **Live view** of what the camera sees. It starts by itself and can be turned off with the "Live view" switch under the picture, which saves battery on both the camera and the phone. The camera sends frames at its own rate; the app has no control over it, but the "Quality" chips under the switch choose the picture size the camera streams: Low (320x240) or Standard (640x480). A lower size should put less load on the camera and the Wi-Fi link (not yet measured).
* **Shutter** button, which releases the shutter. The volume keys do the same.
* **Zoom slider** under the picture: drag to a focal length and the app zooms there, using the live view's zoom value as feedback (so it needs live view on). Far away it zooms continuously, then it finishes with short taps. Below the slider, `<<` `<` `>` `>>` zoom wide or tele while held (double arrows fast, single arrows normal). The camera itself can only zoom while a direction is held, which is why the slider works by chasing its target; it gives up after 12 attempts, and the first few seeks may not land exactly.
* **Zoom value** under the picture: the focal length in 35 mm equivalent millimetres (including the camera's digital zoom range), with a bar between the lens's minimum and maximum. It comes with the live view stream, so it is only shown while live view is on.
* **Battery and remaining shots** (as far as the camera reports them). "Show camera state" lists everything the camera reports, including its temperature level.

The notification and automatic reconnect described for the viewing mode apply here too. "Disconnect" or Back returns to the connection choice. If you switch between remote shutter and viewing without disconnecting from the camera, the app puts the camera into the right mode for you.

---
## Automatically Send Images as you Take Them
Start by opening the menu on your camera. Navigate to the Wi-Fi sub-menu.

<img src="menu-screenshots/main-menu.jpg" width="400">

Your screen should look like this:

<img src="menu-screenshots/wifi-menu.jpg" width="400">

Open "Wi-Fi Function" and choose "New Connection" (even if you've already tried Panasonic's official app, a new connection is probably still required)

<img src="menu-screenshots/new-connection.jpg" width="400">

From the resulting menu, choose "Send Images While Recording":

<img src="menu-screenshots/send-images.jpg" width="400">

Select "Smartphone" as the destination

<img src="menu-screenshots/choose-destination.jpg" width="400">

Shutterlink supports both regular wifi networks and the camera's hotspot. Since you will probably be using the auto-send functionality in the field, we will choose "Direct" as the connection method.

<img src="menu-screenshots/connection-type.jpg" width="400">

Choose "Manual Connection"

<img src="menu-screenshots/manual-connection.jpg" width="400">

The camera will prompt you to connect to its WiFi network with a screen like this one. Once you see this screen, you can continue this guide on your phone.

<img src="menu-screenshots/please-connect.jpg" width="400">

Open the Shutterlink app. You'll immediately be prompted to select a Wifi network to join. Connect to the camera's network and click "Done." If you accidentally close this box or don't see the camera's network, please connect to it from your phone settings instead. On many devices, you may need to choose "Stay connected" on your phone after connecting to the camera since the hotspot doesn't have internet.

<img src="menu-screenshots/app-connect.png" width="400">

The camera screen should change to one that looks like this:

<img src="menu-screenshots/device-connected.jpg" width="400">

On your phone, select "Create Background Link" and click "Connect"

<img src="menu-screenshots/mode-select-2.png" width="400">

The app shows a status screen. It displays "Searching for camera" until it finds the camera, at which point it will attempt to pair. Until the app starts announcing itself the camera may say you need to open the Image App; that is normal. Keep Shutterlink open in the foreground for the whole session, since the connection stops when the app does. When you see "Connection Successful," check the camera to confirm the image settings. It may be several seconds until the camera recognizes the connection. Eventually, the camera will display this screen:

<img src="menu-screenshots/select-destination.jpg" width="400">

Select "Shutterlink," and wait a second until the camera displays a screen like this one:

<img src="menu-screenshots/camera-connected.jpg" width="400" alt="Camera says connected">

Now, you can either change the image settings or leave them as-is. By default, the camera will send a half-resolution copy of the images you take. You can change this to send anything from 640x480 images to full-size originals. Medium quality typically provides good results without taking a long time to send images. Once you have the settings set the way you like them, click "Set."

The camera is now connected. When you take a picture, a copy will automatically transfer to your gallery, under the camera's own file name (for example `P1110078.JPG`) in a folder named after the camera model in `DCIM`. If the camera's model name can't be read the folder is called `Lumix`.

The screen shows a progress bar for the picture being sent and a grid of everything received in this session. Tap a picture to see it full screen with its details (received time, size, when it was taken and the camera settings), or press "Open" to view it in your gallery app. A transfer that fails is shown as a red tile and its partial file is removed. If a picture with the same name already exists on the phone, for example after a card swap restarted the numbering, the new one is saved as a separate copy and marked.

Like the viewing mode, the link keeps running as a foreground service with a notification (showing the status and how many pictures arrived) while the app is in the background or the screen is off, and it restarts discovery by itself if the Wi-Fi drops and comes back. Press the Stop link button, Back, or the Stop button in the notification to end it; you can then press Connect again to restart it.

---
## Subsequent connections
The pairing processes above can be done at any time, but the camera will save the connection after you do it once. For subsequent connections, you can choose "Select a Destination from History" from the Wi-Fi menu

<img src="menu-screenshots/select-from-history.jpg" width="400" alt="Camera says connected">

Then choose the connection from your connection history. In this picture, the auto-send connection is on top and the remote view connection is the bottom one. You can also save these connections as favorites in order to put them in the favorites menu. Once you select one of these options, the camera will display "Connecting....," at which point you can open the app and connect to the camera's hotspot.

<img src="menu-screenshots/choose-previous.jpg" width="400" alt="Camera says connected">

---
## Troubleshooting
* **The app says the phone is on a different Wi-Fi network.** Android likes to jump to a network with internet, and the camera's has none. Press "Open Wi-Fi settings" in the app and select the camera's network again. On many phones you can tell Android to stay connected to it.
* **The phone must be on the camera's Wi-Fi.** If the app says "No Wi-Fi connection found", join the camera's network (for example `FZ85-xxxxxx`) and try again. It is fine for mobile data to stay on; Shutterlink sends its announcements over the camera's Wi-Fi.
* **The camera says to open the Image App and never lists Shutterlink.** Make sure the camera is waiting in the "Send Images While Recording" flow and press Connect on "Create Background Link" in the app. If that still fails, collect logcat (`adb logcat -s System.out`); the lines starting with "SSDP" show what the camera and phone exchanged.
* **Picking a date is slow or the count looks wrong.** The camera is asked for dates one picture at a time, so this can take a few seconds. If you changed the camera's clock, pictures taken before the change may not be in date order and a date can be missed.
