# Choosing how patched apps are installed

Morphe patches the APK, but something else has to put it on your device. That something is
the installer, and which one you pick decides whether installing takes a confirmation dialog
or happens silently, whether the original app survives, and what happens when a new version
of the app comes out.

The default works everywhere and needs no setup. Read on if you have root, Shizuku or Dhizuku, or if
Google Play keeps trying to overwrite your patched build.

## Where the setting lives

Open **Settings → Installation**. The **Default installer** section lists everything available
on your device, **After patching** decides what happens once an app is patched, and on a rooted
device **Patch mode** decides whether apps are patched for root mount. The row in the settings
shows the installer you picked.

<p align="center">
  <img src="images/installers/01-select-installer.jpg" width="320" alt="Installation settings with the default installer list" />
</p>

Options your device cannot use are greyed out with the reason underneath, for example
**Install Shizuku or Sui to use this option**. Tap one to select it, there is nothing to
confirm.

## The installers

### System installer

The Android package installer, and the default. Android shows its usual confirmation screen,
and the first time you install anything from Morphe it asks you to allow installs from
unknown sources.

This works on every device with no extra software. The trade-off is a confirmation tap for
every install, and if the unpatched app is still installed you have to uninstall it first,
because the patched build is signed with a different certificate.

### Root install

Rooted devices only. Installs silently with root, with no confirmation dialog. Like the other
installers, it installs only for the user Morphe runs in, leaving a work profile or private space
alone.

Root mount is not an installer, since a mounted app is never installed. See
[Root mount](#root-mount-in-detail) below.

### Shizuku

Installs silently through [Shizuku](https://shizuku.rikka.app/), Shizuku+ or Sui, with no
confirmation dialog at all. One of them has to be installed, running, and have granted Morphe
permission, Morphe tells you which of those is missing.

While Shizuku is the default installer, **Status** on it opens the **Shizuku status** page:
whether it is supported and running, whether permission is granted, and the app that provides
it, with buttons to request permission or open that app.

### Dhizuku

Installs silently through [Dhizuku](https://github.com/iamr0s/Dhizuku), with no confirmation
dialog. Dhizuku shares the rights of the device owner, so it has to be installed, activated as the
device owner, and have granted Morphe permission. Once activated it stays the device owner after a
reboot, without USB debugging. Morphe tells you what is missing and offers the buttons to fix it.

> [!WARNING]
> Activating Dhizuku through Shizuku can delete your private space and everything in it, without
> asking first ([Dhizuku#359](https://github.com/iamr0s/Dhizuku/issues/359)). Back up what you keep
> there before you activate it this way.

Dhizuku 2.14.0 can forget the permission it granted Morphe after a reboot
([Dhizuku#386](https://github.com/iamr0s/Dhizuku/issues/386)). If installs stop working after one,
grant it again.

Android only lets a device owner install under its own name, so Dhizuku shows up as the install
source and **Install as Play Store** is not available. Android also shows a notification that the
app was installed by your admin, and Morphe does not reopen by itself after updating itself this way.

### Third-party installers

Any installer app detected on your system also shows up in the list. Morphe hands the APK
over and waits for the app to show up installed, since these installers report nothing back.
If it is not installed after about a minute spent in Morphe, the install counts as unconfirmed
and you can try again.

## The shared options

Below the installer list are the settings that apply to whichever installer you selected.

### Install as Play Store

Offered for the system installer, root install and Shizuku. Records Google Play Store as the
installation source for the patched app. With the system installer it is only a request: Android
may keep Package Installer as the source shown in app info, while Google Play still treats the
app as one it installed. This can help services that check the install source, for example
Android Auto, though it is not guaranteed on every app, device, ROM, or Android version.

> [!WARNING]
> With Play Store recorded as the source, Play may offer updates for the patched app.
> Installing such an update overwrites your patched APK with the original and removes every
> patch. If you use this, open the app's Play Store page, tap the three-dot menu, and choose
> **Turn off updates**.

Morphe shows this warning and asks you to confirm before enabling the option.

### After patching

- **Install automatically** - the patched APK is installed, or mounted, the moment patching
  finishes, without you returning to the app. Root install, Shizuku and Dhizuku do this for any install.
  The system installer manages it only where Android lets Morphe update an app it installed
  itself, which means replacing a build Morphe put there, with the same signature. Anything
  else waits for you to tap **Install**.
- **Ask which installer** - every install asks which installer to use, the default one
  preselected. A root mount needs no installer, so it waits for you to tap **Mount**.
- **Install manually** - nothing happens until you tap **Install**, which uses the default
  installer, or **Mount** for a root mount.

### Auto-uninstall on conflict

Shizuku and Dhizuku with **Install automatically** only, and off by default. When a silent install fails
because the installed app has a different signature, Morphe uninstalls the existing app first
and then installs the patched one.

> [!WARNING]
> This erases that app's data. If the patched APK then fails to install for another reason,
> the previous app is already gone.

### Install anyway

Rooted devices only. The page shown for a signature conflict offers **Install anyway** next to
**Uninstall**, which installs over the existing app and keeps its data.

Root alone is not enough for this to succeed. Android still verifies the certificate, so the
install only goes through on devices running a module that patches that verification out of the
framework. Without one, the install is rejected and the conflict page comes back.

## Root mount in detail

Root mount does not install the patched app at all. The unpatched app stays installed, and
Morphe bind-mounts the patched APK over it. Android keeps seeing the stock app: same package,
same signature, same data directory.

That buys you two things ordinary installs cannot offer:

- **Updates without data loss.** Since the app's data belongs to the stock app, replacing the
  patched layer never touches it.
- **No GmsCore needed.** The patched app runs under the stock app's identity, so patches that
  normally require GmsCore work without it.

Morphe writes a Magisk-style module for each mounted app, so the mount is restored
automatically after a reboot. The module also covers a restart of the Android framework without
a reboot, which some ROMs and modules offer as a soft reboot: it lifts the mount while the system
starts again, so Android does not take the patched APK for a broken install and remove the app,
and mounts it back once the system is up.

### Choosing the mode

Root mount is a patch mode, decided **before** patching. On a rooted device, **Patch mode** in
**Settings → Installation** offers:

- **Standard install mode** - patches as a normal APK with GmsCore support, and your default
  installer is used afterwards.
- **Root mount mode** - patches for mounting over the stock app.
- **Ask every time** - the default. Morphe asks with a **Choose patch mode** dialog each time
  you start patching.

> [!IMPORTANT]
> The patch mode cannot be changed after patching. To switch, patch the app again in the
> other mode.

In root mount mode the APK download step also changes: you **do** install the original APK,
because the stock app has to be present for the patched one to mount over it. In standard
mode you leave the downloaded APK uninstalled.

### Managing a mounted app

Open the app's page from its card on the Morphe home screen. A mounted app is marked
with a **Mount** badge and offers **Remount** and **Unmount**, an unmounted one offers
**Mount**. Unmounting leaves you with the plain stock app, mounting brings the patches back.

### Limits and gotchas

- **Branding cannot be changed.** A custom app icon or display name does not apply to a
  mounted install, see [Creating a custom app icon](custom-app-icon.md).
- **Versions must match.** The installed stock app has to be the exact version the patched
  APK was built from. If they drift apart, Morphe refuses to mount and tells you which
  version to install.
- **KernelSU and APatch users**: disable module unmounting or hiding for apps installed with
  root mount. Otherwise the stock app may keep running even though Morphe reports it as
  mounted. With [NoMount](https://github.com/maxsteeel/nomount) 2.2.0 or newer, installed as a
  module or built into the kernel or the root manager, Morphe redirects the app to the patched
  APK in the kernel instead of mounting it, which module unmounting does not affect and the
  mount table does not show. Keep the app off NoMount's own exclusion list, or it sees the
  stock APK.
  A module an older Morphe wrote does not find a built-in NoMount at boot until the app is
  installed or updated with root mount again.
  To keep the mount table clean, turn on **NoMount only** in **Settings → Installation**. A
  preinstalled app's system copy is then redirected to the stock APK with NoMount as well, and
  when NoMount is missing or its redirect fails the app stays unmounted instead of being bind
  mounted. The setting applies to an app the next time it is mounted or installed, and a stock
  APK mounted over the system copy before stays there until the next reboot.
- **Treat Wheel** hides the mount from every app but the patched one, so no other app sees it.
  Morphe's module declares itself to Treat Wheel, so with a release newer than 0.0.11 installed
  and its ReVanced mount hiding on, there is nothing to set up. Older releases do not know the
  Morphe module type and leave the mount in place. A module an older Morphe wrote gets the
  declaration the next time the app is installed or updated with root mount.
- Root mount only handles apps that were patched in root mount mode. Standard patched APKs go
  through the default installer.

## Which one should I use?

| Situation | Pick |
| --- | --- |
| No root, no Shizuku | **System installer** |
| You want installs without confirmation taps | **Shizuku** |
| Rooted, and you want installs without confirmation taps | **Root install** |
| Rooted, and you want to keep app data across updates | **Root mount mode** in **Patch mode**, or chosen when asked |
| A service refuses to work unless the app came from Play | **Install as Play Store**, and turn off Play updates for that app |
| You switch between methods often | **Ask which installer** and **Ask every time** |

## Troubleshooting

| Problem | What to do |
| --- | --- |
| "Uninstall required" or a signature conflict | The unpatched app is still installed. Uninstall it, which erases its data, or use root mount instead. On rooted devices you can also try **Install anyway** |
| Shizuku option is greyed out | Install Shizuku, Shizuku+ or Sui first |
| Shizuku option carries a warning | Shizuku is not running, or has not granted Morphe permission. **Open Shizuku** leads to its app, and **Status** shows what is missing |
| Dhizuku option carries a warning | Dhizuku is not active, or has not granted Morphe permission. If **Request permission** shows nothing, Dhizuku may be set to turn requests down, so tap **Open Dhizuku** and allow Morphe there |
| "Installer unavailable" | Fix the underlying issue and tap **Retry**, or **Choose another installer** |
| Play Store replaced the patched app with the original | Turn off updates for that app on its Play Store page. Tap the notification or open the app in Morphe and use **Restore** to reinstall the matching stock version and remount |
| Mount fails with a version mismatch | Install the stock version that matches the patched APK, then mount again |
| "NoMount driver protocol ... is outdated" | Update NoMount to 2.2.0 or newer, or the kernel or root manager it is built into, and reboot the device |
| Morphe says the app is mounted but the stock app still runs | On KernelSU or APatch, disable module unmounting or hiding for that app, or install NoMount 2.2.0 or newer. With NoMount, take the app off its exclusion list. Morphe warns on the app's card and page when it finds one of these, for a bind mount only once the app runs |

## Next steps

- [Patching an app in Simple mode](patching-simple-mode.md)
- [Patching an app in Expert mode](patching-expert-mode.md)
- [Updating a patched app](updating-patched-apps.md)
- [Creating a custom app icon](custom-app-icon.md)
