# The home screen and managing apps

The home screen is the app list Morphe opens on. Beyond tapping a card to patch, it lets you
reorder, group, hide, and act on several apps at once, so a long list stays yours.

## The app list

<p align="center">
  <img src="images/common/choose-app.jpg" width="320" alt="Home screen with the list of patchable apps" />
</p>

Each card shows an app and one line on its state:

| Line | What it means |
| --- | --- |
| **Not patched yet** | Morphe has no build of the app yet |
| A version | The app is patched and up to date, at this version |
| **New patches** | Newer patches are out for the version you have |
| **Update to** a version | The sources support a newer version of the app |
| **Uninstalled** | The patched app is gone from the device |
| **Unpatched version installed** | A version without the patches replaced the patched one |
| **Unverified** | Morphe could not confirm that the installed app is the build it patched |
| **Patch hidden from the app** | The app is mounted but still opens unpatched, see [Troubleshooting](installers.md#troubleshooting) |

While an update is out, the card ends with a button that starts it, as **Patch** on the app's page
does.

Tapping a card starts patching if the app is not patched yet, and opens the app's page once it
is, see [Updating a patched app](updating-patched-apps.md).

Two gestures work directly on a card. Drag it aside until the action under it fills with color,
then let go:

- **Swipe right** - shows the patches available for that app.
- **Swipe left** - hides the card from the home screen.

**Card swipes** in **Settings → Appearance → Home screen** changes what each direction does:

| Action | What it does |
| --- | --- |
| **Patches** | Shows the patches available for the app |
| **What's new** | Shows the patch notes of a patched app |
| **Patch** | Starts patching the app, or rebuilds it if it is already patched |
| **Add to queue** | Adds the app to the batch queue, which waits on the home screen |
| **Open** | Opens the app if it is installed |
| **Reinstall** | Installs the saved patched APK again after the app was uninstalled |
| **Patch sources** | Chooses which sources patch the app. At least one always stays on |
| **Hide** | Hides the card from the home screen |
| **Delete** | Deletes the patched app from the device and from Morphe |
| **Switch page** | Turns to the next page, as a swipe beside the cards does |
| **None** | Keeps the card still |

An action that has nothing to do for an app, such as **What's new** for one not patched yet, shows
faded under the card and does not run.

Long-pressing a card enters multi-select.

The bar at the bottom switches between **Sources**, see [Managing patch sources](patch-sources.md),
**Apps**, this list, and **Settings**. The buttons in the header are **Sort**, **Select other
apps**, and **Search apps**. Long lists get a floating button to jump back to the top.

## Searching and sorting

**Search apps** opens a field that filters the list by app name. **Sort** opens the **Sort and
filter** panel, with three rows: **Sort**, **Filter**, and **Group**. **Sort** offers:

| Order | What it does |
| --- | --- |
| **Recommended** | Patched and pinned apps first |
| **Manual** | Your own order, long-press an app and use **Reorder list** |
| **Name (A-Z)** and **(Z-A)** | Alphabetical, either direction |
| **Updates first** | Apps with newer patches or a newer supported version on top |
| **Recently patched** | The apps you patched most recently first |

**Filter** narrows the list to apps you have patched, apps you have not, apps currently
installed, apps installed but not patched, apps no longer on the device, or **Clones**, the
builds that carry a package name of their own and sit next to the original app. Filtering is
temporary and leaves your order untouched, and the sort button stays highlighted while one is
active. **Reset** in the panel header puts everything back to the defaults.

## Grouping

**Group** in the same panel splits the list, with:

- **None** - one flat list.
- **Sources** - apps grouped by the patch source that provides them, handy when you run more
  than one source.
- **Categories** - your own groups.

To fill a category, select apps, tap **Move to category**, and pick one or make a new one with
**Add category**. Tap a category to fold it, or long-press it to rename, reorder, or delete it.
Deleting one moves its apps back to **Uncategorized**, nothing is lost.

Setting **Group** back to **None** keeps your categories for later.

## Hiding apps

Swiping a card left hides it, which is useful for apps you never patch. Morphe asks you to
confirm. Hidden apps are not gone: the **Hidden** row at the end of the list opens the **Hidden
apps** page, where a tap brings an app back. Long-press one to pick several, or tap **Show all**
in the header to bring back every one.

## Multi-select

Long-press any card to select it, then tap others to add them. The header shows how many are
selected, next to **Reorder list**, **Select all** and **Cancel**. The bar at the bottom offers:

- **Patch** - patches everything you selected in one queue, see
  [Patching several apps at once](batch-patching.md). While a queue is waiting, the button reads
  **Add to queue** instead.
- **Sources** - decides which of your sources the selected apps are patched from, see
  [Choosing sources per app](patch-sources.md#choosing-sources-per-app).
- **Hide** - takes the selected cards off the home screen.

**More** at its end holds the rest:

- **Move to category** - while the list is grouped by categories.
- **Reinstall** - for selected apps that are uninstalled but still have a saved patched APK.
- **Delete** - uninstalls the selected patched apps along with their data and deletes their saved
  patched and original APKs. Your patch selection and options are kept. To uninstall apps but
  keep their APKs, use the [saved APKs list](storage-and-saved-data.md#saved-apks).

With a large font the buttons that no longer fit move to **More** too.

**Select all** takes the cards the list shows, so search or filter it first to pick just a part.
In a grouped list it keeps to the group you started in.

**Reorder list** lets you drag the apps into place. In a grouped list it orders the apps of one
group at a time.

## Other apps

**Select other apps** in the header opens patching for apps outside the built-in list: pick any
APK from storage, or any app already installed on the device. An APK shared to Morphe from
another app starts the same way, but only in Expert mode.

Patching such an app only makes sense with universal patches, or with a source that declares
support for it.

## Personal touches

- **Greeting** - the question above the list changes with the time of day. It can be turned
  off with **Greeting phrases** in **Settings → Appearance → Home screen**.
- **Re-patch notice** - the banner above the list when patched apps have fallen behind, see
  [When patches move on](batch-patching.md#when-patches-move-on). It can be turned off in the
  same place.
- **More apps card** - the card under the apps that leads to community patches, also in the same
  place.
- **App icons and colors** on the cards come from the app itself or from the patch source's
  metadata.

## Next steps

- [Patching an app in Simple mode](patching-simple-mode.md)
- [Updating a patched app](updating-patched-apps.md)
- [Managing patch sources](patch-sources.md)
