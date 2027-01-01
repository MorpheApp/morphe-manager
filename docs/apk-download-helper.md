# Using an APK download helper

Patching starts with the original, unpatched APK, and Morphe normally sends you to a website
to fetch it by hand. A *download helper* is a separate app that does that part for you and
hands the downloaded file straight back to Morphe.

Morphe ships no helper of its own and does not endorse any. The integration is an open intent
contract: any app can implement it.

## Turning it on

**Settings → APK download helper**, in the **Files** section. The entry only appears once an
app implementing the contract is installed, and its subtitle counts the trusted ones. It opens
a list of every installed helper with its version, package name and the app that installed it,
and each helper has its own switch. No helper is trusted by default, and turning one on asks
you to confirm with **Trust**.

Once at least one helper is trusted, the download page gains a **Use a helper app** button
next to the one that continues to the website. Only trusted helpers are offered there. While a
helper is installed but none is trusted, **Review helpers** on that page leads to this list.

With a trusted helper, the list also shows these switches:

- **Open helper right away** - skips the download instructions and opens the helper. Morphe
  still asks when several helpers are trusted, or when it cannot verify the signature.
- **Download APKs automatically in batch** - **Start** first has the helper fetch every APK that
  is missing or older than the newest version the patches support, see
  [Patching several apps at once](batch-patching.md). **Stop downloads** ends that early.
- **Download unverified APKs automatically** - does so for APKs whose signature Morphe cannot
  check as well. Shown while the previous switch is on.

## What happens when you use it

1. Morphe shows which app the file will come from and asks you to confirm with **Open helper**.
   When several helpers are trusted, you pick one.
2. The helper opens with a description of the APK Morphe needs: package name, the app's accent
   color, version and its build codes (and the one that matches your device's ABI), the lowest
   Android version it runs on, other versions that would also work, your device ABIs, the device
   type the build is for (phone, TV, wearable or car), the archive format the patch bundle
   expects, and two web addresses: Morphe's own search link for the build, which redirects to a
   download page, and a plain search as a last resort.
3. The helper downloads the file and returns it. Morphe then treats it exactly like a file you
   picked yourself.

Morphe never lets a helper install anything. If an unpatched app has to be installed first for
a mount install, Morphe does that itself.

## What Morphe checks

A helper is a convenience, not a trusted source. Every file coming back goes through the same
checks as a manual selection:

- the package name matches the app you chose,
- the version is one the patch bundle supports,
- the signature matches what the patch bundle declares.

The signature check has limits worth knowing about. It needs Android 11 or newer, because
older versions cannot read a signature out of an archive file, and it needs the patch bundle
to declare the expected signatures. When Morphe cannot verify the signature, the confirmation
dialog says so before you continue.

## Writing a helper

The contract lives in
[`ApkDownloadHelperContract.kt`](../app/src/main/java/app/morphe/manager/util/ApkDownloadHelperContract.kt).
In short, a helper declares an exported activity with an intent filter for
`app.morphe.manager.action.DOWNLOAD_ORIGINAL_APK` and `android.intent.category.DEFAULT`, reads
the request from the intent extras, and answers with `RESULT_OK`, the downloaded file in
`Intent.setData`, and `FLAG_GRANT_READ_URI_PERMISSION` so Morphe can open it. The answer must
use a `content://` Uri; a result without the flag, or on any other scheme, is rejected before
Morphe reads anything.

Requests are always sent to the exact component the user picked, so a helper is never invoked
just for claiming the action.

## Troubleshooting

| Problem | What to do |
| --- | --- |
| The entry is missing in Settings | No installed app implements the contract |
| The button is missing on the download page | No helper is trusted, or the trusted one was uninstalled since Morphe last looked |
| "The helper app did not return an APK" | The helper finished without handing back a file. Use the button that continues to the website to download it by hand |
| "The helper app did not grant access to the APK it returned" | The helper answered without `FLAG_GRANT_READ_URI_PERMISSION` |
| A wrong package or version warning | The helper returned a different app or version than the one requested |

## Next steps

- [Patching an app in Simple mode](patching-simple-mode.md)
- [Using the built-in file picker](file-picker.md)
