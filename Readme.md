# Shutterlink
An open-source Android app to connect to Panasonic Lumix cameras. This project is not affiliated with Panasonic in any way.

## Why?
I created this application to make the wireless functions of older Panasonic cameras compatible with newer versions of Android. I got tired of moving my pictures with an SD card reader, and it felt like a shame to keep doing this when the camera has WiFi functionality. Shutterlink supports both viewing the camera contents and auto-downloading images as you take them.

## What can it do?
- Browse every picture on the camera as thumbnails, and tap one to preview it in the app with its date, size and shooting details before downloading it.
- Download a single picture or video, or batch-download everything taken on a day you pick in a calendar (pictures already on your phone are skipped).
- Remote shutter: live view of the camera's viewfinder, an on-screen shutter button and a zoom slider with the current focal length, a live view quality choice, plus the battery and remaining shots. The volume keys also release the shutter.
- Background link: the camera sends each picture to the phone as you take it. A screen shows the status, the progress of the picture being sent and everything received so far.
- Keeps working with the screen off or the app in the background (a notification with a Stop button is shown), and reconnects by itself when the camera's Wi-Fi drops and comes back.

## Does it Work With my Camera?
I don't know. I developed it for my G85 and GM1, so to the best of my knowledge those both work. The DC-FZ85 has also been tried and works for both viewing/downloading and background link. I don't know how well other models will work; if you have a camera and are willing to test it, I would love to know what works and what doesn't.

## How do I use it?
I made a simple guide to setting up your camera [Here](getting_started.md)

## Known bugs?
Yes. This project is in alpha, so it is not perfect.
- All portrait photos are displayed sideways in the thumbnail list. I have no idea how the official app fixes this since my camera doesn't seem to return orientation data with the thumbnail list.
- ~~You cannot download videos. If you try, the app will immediately crash.~~ Fixed 4/12/24
- Trying to download an image after your phone disconnects from the camera will cause a crash.
- Thumbnails are slow to load from some cameras, but this is probably a hardware limitation.
- Requesting an old page before the current one is finished loading will result in slow loads and the remaining results being appended to the older page of content.
- Some cameras (the DC-FZ85, for example) do not report picture dates in their file list. Shutterlink asks for each picture's date separately, so picking a date can take a few seconds.

For troubleshooting purposes, logcat will give you a ton of information. If you are running into connection issues, give that a try.

## Roadmap
Planned for the remote shutter, roughly in this order:
- Measure what the live view quality setting changes (frame rate, camera heat and battery) and choose a good default.
- Camera settings from the phone: aperture, ISO, shutter speed and exposure compensation. Reading them already works; changing them needs the matching camera requests worked out.
- Tap on the live view to focus there.
- Make the connection more robust: time out a camera that stops answering and say so, instead of staying on "connecting".
- Tune the zoom slider (its distances are estimates) and test it on more cameras.

Ideas, not planned yet: shooting modes such as video recording from the remote screen, and a faster way to reconnect to the camera's Wi-Fi.

## May I help?
Yes! PRs, logcat history, however you want to help. This project is really just for me to use my camera, but if you get some value out of it you're welcome to give back. My goal is to make my camera functional again, I don't think this project will ever completely replace the Image App. The sky is the limit and your vision is the future.
