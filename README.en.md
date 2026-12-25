# Sterklicht Art-Net Sniffer

[Nederlands](README.md) · English

_Checks both Art-Net and sACN._

An Android app that shows whether [Sterklicht](https://github.com/Bonzo261/sterklicht)
is sending DMX over Art-Net and sACN. The phone listens on the Wi-Fi network for
Art-Net (UDP port 6454) and sACN/E1.31 (UDP port 5568, multicast and unicast) and
shows what comes in, in the same style as the lighting desk.

The app follows the language of your phone: Dutch on a Dutch phone, English on any
other. The texts are in `app/src/main/res/values-nl` and `app/src/main/res/values`.

## What you see

- **Is it arriving?** In large print: *Receiving Art-Net + sACN*, *Signal lost* or
  *Waiting for signal…*. For each protocol you see the sender and the number of universes.
- **Packets per second, received and missed.** Sterklicht sends 44 packets per second
  per universe. The app checks the sequence numbers and counts missed packets and
  packets that arrive out of order (for sACN following the E1.31 rules).
- **Output per channel.** Choose a stream (such as *Art-Net 1* or *sACN 1*) and see all
  512 channels, just like the *Output* tab in Sterklicht, in % or 0–255. A channel that
  has just changed gets a yellow outline; tap a channel for details.
- **Warnings**, for example when two sources send to the same universe, or when far
  fewer than 44 packets per second arrive. For sACN you also see the source name and
  priority, and whether Sterklicht ended the stream properly.
- **Hold** freezes the grid, so you can take your time to look.

Universes are numbered as in Sterklicht: universe 1 = Art-Net 0:0:0 = sACN 1
(multicast 239.255.0.1). For sACN multicast the app joins universes 1 to 16; over
unicast every universe comes in.

## Installing

GitHub builds the app on every change. Download `sterklicht-artnet-sniffer.apk` from
the latest **Release** (on the right of the repository page) and open it on your phone.
If Android asks, allow installing from an unknown source. New versions install over
the old one.

## Getting a signal

1. Put the phone and the Sterklicht computer on the same network.
2. In Sterklicht, go to **Settings › Network › Set up outputs…**, choose the network
   card of that network and turn on **Art-Net**, **sACN** or both.
3. Nothing coming in? Choose **To one node** and enter the IP address shown at the
   bottom of the app. Many Wi-Fi routers handle broadcast and multicast badly.
4. If your nodes are on a 2.x.x.x network, the phone only sees that when it is on that
   network too.

The app only listens while it is in the foreground, and keeps the screen on.

## Building

`./gradlew assembleRelease` (JDK 17, Android SDK 35). Run the tests for the Art-Net and
sACN code with `./gradlew testDebugUnitTest`.

The key `app/sterklicht-sniffer.keystore` is in the repository on purpose, so that every
build has the same signature. It is only for this test app.

## Licence

The sniffer is part of Sterklicht and has the same licence: free software under the [GNU General Public License version 3](LICENSE) (or later). You may use, share and change it; if you distribute a modified version, you must also do so under the GPL and with the source code.
