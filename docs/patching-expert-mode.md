# Patching an app in Expert mode

Expert mode turns off Morphe's curated defaults and hands you the patch list. You decide
which of the 100+ patches are applied, configure their options, and watch the patcher work
with live logs and memory usage.

The overall flow is the same as [Simple mode](patching-simple-mode.md), with three
differences: you get every compatible app version to choose from, a patch selection screen
before patching, and an expanded patching screen.

> [!WARNING]
> Misconfiguring patches can produce an app that crashes on launch or misbehaves in subtle
> ways. If something breaks, the first thing to try is **Recommended patches** in
> [the Selections panel](#the-selections-panel), which restores the same selection Simple mode
> would use.

## 1. Enable Expert mode

Expert mode is off by default. Open **Settings** and turn on **Expert mode** in the
**Patching** section. Morphe asks you to confirm, and the **Settings** button in the bottom bar
gets an extra mark while the mode is on.

The switch changes how the whole patching flow behaves, so you can turn it back off at any
time and return to Simple mode.

> [!NOTE]
> Patch options move with the mode. In Simple mode they live in **Settings → Patch options**,
> in Expert mode they are configured per patch on the selection screen in step 4, and the
> same row of the settings turns into **Patch selections**, your saved choices per app, see
> [Storage and saved data](storage-and-saved-data.md#patch-selections). Expert mode also adds
> **Access tokens** to the **Updates** section, and turns on the
> [built-in file picker](file-picker.md).

### Optimize for device architecture

One setting worth knowing before you patch is **Optimize for device architecture** in
**Settings → Patcher**, which strips everything the build does not need on your phone. It is
off by default and applies to both kinds of input:

- **A split APK bundle** (APKM, APKS, XAPK) is merged into a single APK before patching.
  With the option on, Morphe skips the modules that do not apply to your device while
  merging: other CPU architectures, other locales, and other screen densities.
- **A plain APK** keeps its native libraries for every architecture. With the option on,
  Morphe removes them after patching and keeps only the one your device actually loads.

The result is a noticeably smaller APK, often by a third or more on apps that ship libraries
for every architecture.

> [!IMPORTANT]
> The output only runs on devices like yours. Do not share an optimized build, and patch
> again without the option if you want a portable APK, for example one to install on a
> second device with a different CPU.

## 2. Choose the app to patch

Identical to Simple mode: open the home screen and tap the app you want to patch.

<p align="center">
  <img src="images/common/choose-app.jpg" width="320" alt="Home screen with the list of patchable apps" />
</p>

## 3. Pick an APK version

In Expert mode the page lists every version the patches declare support for, not just the
recommended one.

<p align="center">
  <img src="images/patching-expert-mode/02-apk-availability.jpg" width="320" alt="Version list with the recommended version picked" />
</p>

- **Recommended** - the version the patches are built and tested against. Pick this unless
  you have a reason not to.
- **Experimental** - support is early and may be unstable or incomplete. Morphe asks for an
  extra confirmation before patching one of these. These versions are listed only for sources
  with **Experimental app versions** turned on, see
  [Managing patch sources](patch-sources.md).
- **Saved** - the version of the original APK Morphe kept from an earlier run.
- **Installed** - the version the app is at on your device right now.
- **No badge** - an older supported version.

When the original app on your device is newer than every version the patches support, a line
under the list says so, so you can tell at a glance that its APK is of no use here.

Tap a version to select it, then choose how to provide the file:

- **Yes, help me find it** - opens the download instructions for the selected version,
  exactly as described in [steps 3 to 5 of the Simple mode guide](patching-simple-mode.md#3-follow-the-download-instructions).
- **No, I already have it** - opens the file picker directly.
- **Use saved copy** - reuses an original APK you already patched with, no download needed.
  This button only appears when Morphe has one stored.
- **Use installed app** - takes the APK of the original app on your device. This button only
  appears when the patches support its version.

## 4. Select patches

This is the heart of Expert mode. The counter in the header shows how many patches are
enabled out of the total, and the magnifier searches the list by name.

<p align="center">
  <img src="images/patching-expert-mode/03-patch-selection.jpg" width="320" alt="Expert mode patch selection screen" />
</p>

Tap a card to enable or disable that patch. Patches that carry configurable values show a
settings icon that opens their options, for example a custom app name, header logo, or
theme colors, see [Creating a custom app icon](custom-app-icon.md). The icon is highlighted
once you change something, so a patch you tuned is easy to find again. Newly added patches
are highlighted with a **New** badge.

Sources that sort their patches into categories get a sectioned list rather than one long
one. Sources that declare no categories are shown as a flat list.

**Selected patches only** in the header narrows the list to the patches you have enabled, which
is the quickest way to look over a selection before patching. Tap it again to bring the rest
back.

A **Clone** badge marks a patch that builds the app under a package name of its own. Selecting
one means the result installs next to the original app instead of updating it, leaving you with
both. The manager confirms this against the finished APK and asks before installing, so the badge
is an early hint rather than the final word.

If patches for this app come from more than one source, each source gets its own tab, see
[Managing patch sources](patch-sources.md).

A source this app is kept from has no tab here. A button beside the tabs says how many are
missing, and tapping it brings them back for this run only, leaving the decision itself alone,
see [Choosing sources per app](patch-sources.md#choosing-sources-per-app).

### The Selections panel

**Selections** in the header opens a panel under the list, so you see right away what it
changes. Two buttons at its top act on the source you are viewing:

- **Enable all** - turns on every patch in the source, the universal ones only with a second
  tap. Rarely a good idea, some patches conflict with each other.
- **Disable all** - turns off every patch in the source.

**Sets** holds whole selections to switch to:

- **Recommended patches** - restores the default selection of the source, the same one Simple
  mode applies. Your safety net when a build turns out broken.
- **Saved selection** - goes back to the selection you previously saved for this app. Greyed out
  when there is none.
- **Your own sets** - type a **Set name** and tap **Save as set** to keep the patches and options
  you have now, then tap the set to come back to them. Its menu renames or deletes it.

The last section, **Copy into** the source you are viewing, lists other saved selections and how
many of its patches each one has. Tapping one copies the patches both have, with their options.

Morphe confirms each of these with a short message so you can see what changed.

When you are happy with the selection, tap **Patch** at the bottom. If you enabled patches
from more than one source, Morphe warns you first, mixing sources can cause compatibility
issues.

### Allow background patching

Before the very first patch in Expert mode, Morphe asks to be excluded from battery
optimization. Some devices stop the patcher when the app is minimized, and this prevents
that.

**Allow** opens the Android system dialog. **Not now** skips it, in which case keep Morphe in
the foreground while patching. The prompt is shown once, and the same choice is available
later in **Settings → Patcher → Battery optimization**.

## 5. Watch the patching process

Expert mode replaces the simple progress ring with a detailed view: overall progress, the
patch counter, live memory usage against the patcher's memory limit, storage throughput and
CPU usage, and the patcher log.

<p align="center">
  <img src="images/patching-expert-mode/05-patching-progress.jpg" width="320" alt="Expert patching screen with logs and memory usage" />
</p>

The log opens with a summary block worth checking if you ever report a problem: app version,
patches version, APK size, patch count, whether the input was a split APK, the runtime and
heap limit, your Android version and device, plus free RAM and storage.

Below it, individual steps stream in as they happen.

The red button at the bottom cancels patching, after asking you to confirm.

## 6. Install the patched app

When the run finishes, the header shows **All done!** and the log ends with a
**Patching succeeded** block: output size, elapsed time, and average and peak memory usage.

<p align="center">
  <img src="images/patching-expert-mode/06-patching-finished-logs.jpg" width="320" alt="Finished patching with the success summary in the log" />
</p>

After a moment Morphe switches to the completion screen on its own.

<p align="center">
  <img src="images/common/patching-complete.jpg" width="320" alt="Patching complete screen with the Install button" />
</p>

Tap **Install** here and Android takes over. If it asks to allow installs from unknown
sources, follow the prompt and grant it.

> [!IMPORTANT]
> The patched app is signed with a different certificate than the original. Patches that give
> the app a package name of its own, as YouTube and YouTube Music get, let it install next to
> the stock app. One that keeps the original package name conflicts with the unpatched app:
> Morphe reports **Uninstall required** and you have to uninstall it first, which permanently
> erases that app's data.

After the first patched app is installed, Morphe asks once about notification permission and
offers a quick feature tour, see
[Two questions after the first install](patching-simple-mode.md#8-two-questions-after-the-first-install).

### Exporting the patched APK

Next to **Install** on the completion screen, **Save** writes the finished APK wherever you
choose and **Share** hands it to another app. **Patching report** opens the warnings and the
whole log of the run, where **Copy** puts it on your clipboard, and **Home** goes back to the app
list.

Morphe keeps its own copy while **Keep patched APKs** is on, which it is by default, see
[Storage and saved data](storage-and-saved-data.md#saved-apks).

## Troubleshooting

| Problem | What to do |
| --- | --- |
| The patched app crashes or misbehaves | Patch again with **Recommended patches**, then re-enable your extra patches one at a time |
| Patching fails partway through | **Patching report** has the log with the failing step, and **Change patches** leads back to the selection, so you can drop the patch that failed. For out-of-memory failures, see [When patching fails](patching-process.md#when-patching-fails) |
| "Multiple patch sources selected" warning | You enabled patches from more than one source. Stick to a single source unless you know the combination works |
| A patch shows a red border | It has required options that are not filled in. Open its options and complete them |
| Experimental version behaves oddly | Expected, patches for that version are still being refined. Use the **Recommended** version for a stable result |

## Next steps

- [Patching an app in Simple mode](patching-simple-mode.md)
- [Choosing how patched apps are installed](installers.md), including silent installs and
  root mount
- [Updating a patched app](updating-patched-apps.md) when new patches arrive
- [The home screen and managing apps](home-screen.md), for sorting, grouping, and hiding
- [How patching works and how to tune it](patching-process.md), when a run is slow or fails
- [Managing patch sources](patch-sources.md), to add patches from other maintainers
- [Backing up Morphe and your keystore](backup-and-keystore.md) before you reinstall or
  switch devices
- [Storage and saved data](storage-and-saved-data.md), to see what Morphe keeps and free
  space
- [Creating a custom app icon](custom-app-icon.md) or
  [header logo](custom-header-logo.md) for the patched app
