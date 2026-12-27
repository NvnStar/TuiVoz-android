# Configuration and privacy

## Choose a server

TuiVoz for Android connects to a server implementing the [TuiVoz API](https://github.com/TuiVibe/TuiVoz) v1 contract. The server handles forum requests and the mobile sign-in exchange. Use a deployment you trust with your account and the content you send through it.

1. On **Chọn máy chủ TuiVoz**, check the suggested address or enter your own HTTPS origin. You can [deploy a server on Vercel](https://github.com/TuiVibe/TuiVoz#deploy).
2. Tap **Tiếp tục**. Setup stays local until this action. The app checks `/api/v1/config` without a bearer token. The server must advertise the submitted origin, including any nonstandard port.
3. Browse as a guest or open **Tài khoản → Đăng nhập với voz.vn** to sign in.

To change the server later, go to **Cài đặt → Máy chủ API** and choose **Kiểm tra và lưu**. **Dùng mặc định** restores the build suggestion after confirmation and works offline. Switching servers returns you to the forum as a guest. Sign in again on the selected server. To recover existing drafts, return to the original server and account.

## Override the build suggestion

The Gradle property takes precedence over the environment variable `TUIVOZ_API_BASE_URL`, followed by `https://tuivoz.vercel.app`. Supply a bare origin such as `https://forum.example.org:8443`. Omit credentials, trailing slash, `/api`, query and fragment.

```sh
./gradlew -PtuivozApiBaseUrl=https://forum.example.org :app:assembleDebug
```

Android lists two HTTPS hosts under **Open by default**: the build's suggested server and `voz.vn`. To include your own server, pass `-PtuivozApiBaseUrl=https://forum.example.org` when building the APK, including `:app:assembleRelease`. Changing the server in Settings cannot change the installed manifest. Treat any URL included in a distributed APK as public.

Inside the app, supported links to the active server and `voz.vn` open in the native reader or the corresponding forum screen. Requests still use the active server. From other apps, automatic opening depends on Android verifying each site's `/.well-known/assetlinks.json` for the installed package and signing certificate. If verification is unavailable, use **Settings → Apps → TuiVoz → Open by default → Open supported links → Add link** and select the domains. You can also share a link to TuiVoz.

Embedded VOZ thread and post links load a preview when visible. The preview shows the thread title, author and forum when available. Post excerpts omit quotes, spoilers and embedded media. The app keeps up to 32 previews in memory for one minute per viewer and server. With Data Saver active, only cached previews are used. If a preview is unavailable, tap the post or thread button to open it directly.

For guest reads from a development server running on the emulator host:

```sh
./gradlew -PtuivozApiBaseUrl=http://10.0.2.2:3000 :app:installDebug
```

Configure that server to advertise `http://10.0.2.2:3000`. The HTTP exception is limited to the configured development origin. Sign-in, writes, protected attachments, `perf` and `release` require HTTPS.

## Sign-in and recovery

The selected server opens a mobile sign-in flow in the browser. Confirm on voz.vn and let Android reopen TuiVoz. An attempt expires after ten minutes. Canceling the browser leaves you in the app with **Chưa hoàn tất đăng nhập**.

If you used VOZ OAuth Helper for the same attempt, tap **Đã nhận mã từ VOZ OAuth Helper?**. Paste the full `vozma26://oauth` return link, or choose **Tôi chỉ có mã** and enter the code and `state:` value from that window. If the state is missing or the attempt expired, restart sign-in. Treat these details as private; keep them out of screenshots, logs and issue reports.

## Recover a draft or attachment

The app saves drafts on this device by server and account. Associate an older draft without a recorded origin only when you recognize its original server. Uninstalling the app or clearing storage can remove drafts.

- **Uncertain send:** A lost response can follow a successful post. Use **Tải lại đích** to inspect the destination. Clear the draft if the message arrived. Continue editing only after checking. A local cleanup warning after a confirmed send is no reason to send again.
- **Interrupted upload or deletion:** Check the destination and any staged files. **Tách ảnh khỏi bản nháp → Tách ảnh** removes the draft's attachment key, staged IDs and inline references while preserving the text. Detaching locally cannot establish what the server has stored or deleted.
- **External upload:** **Chèn ảnh pik.vn** sends the image to an external host through the server and inserts an image link. Choose a forum attachment if you intend to stage a file with the post.

## Continue reading

Home shows up to six pinned forums in saved order. Tap the pencil beside **Bài mới** to add your first pin. Once you have pins, use **Chỉnh sửa** beside **Đã ghim** to manage them and the navigation bar.

**Đọc tiếp** shows the two most recently read threads. Tap a thread to reopen the saved page at the first visible post, or **Xem tất cả** for up to 50 threads. By default, the app saves the thread ID and title, forum, page, post ID and visit time on this device. Each server and account has a separate history, including a guest history.

In **Cài đặt → Quyền riêng tư**, turn off **Lưu lịch sử đọc** to hide the list and pause saving and using local positions. Existing history remains available when re-enabled. **Xóa lịch sử đọc** removes the current server and account's local history and saved positions, including positions from older versions. Server read marks and the separate **Gửi hoạt động đọc bài** setting are unaffected.

## Reading activity on the server

- **Read marks:** When you open an unread thread while signed in, the app can send the thread ID and latest post date on the page to update your unread position. This also happens with local history and optional activity reporting turned off.
- **Optional activity reports:** **Cài đặt → Quyền riêng tư → Gửi hoạt động đọc bài** is off by default. If enabled, the app can send signed-in activity to the selected server at `/api/v1/signals` for account rank evaluation. Opening a thread records the time, thread ID, source and page. Reading reports include the time, thread ID, elapsed seconds, number of posts loaded, depth reached and number of pages viewed. The app skips these reports while Data Saver is active.

The reporting preference applies across accounts and servers on this device. Check it after importing settings. Clearing local history leaves information already sent to the server in place.

## Inbox alerts

By default, opening a known unread alert in **Hộp thư → Thông báo** or from the foreground notification banner marks just that alert as read on the server when the app opens its destination. To turn this off, go to **Cài đặt → Duyệt diễn đàn → Thông báo → Tự đánh dấu đã đọc khi mở thông báo**. Direct links, private messages, thread read marks and reading history are independent. Turning the switch back on leaves earlier visits alone.

Use **Đánh dấu đã đọc** to mark an unread alert or one with unknown status without opening it. If the result is uncertain, use **Tải lại** to check the server before trying again. The app never retries a mark automatically.

The switch applies across servers and accounts on this device. Settings exports preserve your choice, including an explicit off setting. Older backups without this setting use the default (on).

## What stays on the device

- **Identity display:** **Cài đặt → Quyền riêng tư → Hiển thị danh tính** lets you hide or replace your displayed name locally. Posts and messages still use your signed-in account. A custom avatar URL can cause an image request.
- **Cached content:** The app caches forum lists, thread pages and images. Use **Cài đặt → Dữ liệu và hình ảnh → Xóa bộ nhớ đệm** to clear those caches across accounts and servers. Drafts, saved reading positions and files you saved separately remain in place.
- **App storage:** Session tokens use encrypted preferences. Drafts, history and cached content use app-private storage. The app excludes this data from Android backup and device transfer. Save important draft text separately before clearing app storage, uninstalling or changing devices.

## What can leave the device

- **Forum requests:** The selected server handles page views, searches, sign-in, private conversations, posts and protected attachment downloads. The server operator controls how requests are logged and retained. Guest browsing still sends requests to the server.
- **Images:** Image requests omit session credentials. Direct image hosts can see your IP address. **Ảnh qua proxy** sends eligible image URLs to the server. Some failed direct loads can retry through the proxy even when that setting is off.
- **External links:** Tapping an external content link shows the host and full initial address locally, without contacting the site or following redirects. **Sao chép liên kết** puts that address on the system clipboard. **Hủy** closes the sheet. **Mở bằng…** hands the link to Android, which lists available apps or may use the only handler. Opening the link can reveal your IP address to the site and any redirect destinations. Inspection cannot predict the final destination or hide your IP address.
- **Embedded media:** The app can ask the selected server for Flickr previews and to resolve Douyin short links as you browse. Data Saver skips these lookups. Tapping **Phát video Douyin** loads the provider's player in an Android WebView with JavaScript enabled. Playback can connect directly to third parties, which can see your IP address. These lookups, playback and image loading operate independently of link inspection.
- **Stickers and uploads:** Importing an Imgur album sends the album ID through the selected server. Review the [upload destination](#recover-a-draft-or-attachment) before attaching an image or inserting an external link.
- **Settings export:** The **unencrypted JSON file** can contain display and privacy preferences, filters, sticker metadata, recent selections and links saved by older versions. It excludes the selected server, sessions, drafts, pinned forums, reading history, positions and unread cursors. Store it privately.
- **Sharing:** **Chia sẻ ảnh bài viết** shares a rendered PNG and permalink through Android's share sheet. Check the author, embedded images, quotes and text before choosing a recipient.
