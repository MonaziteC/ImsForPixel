# Changelog

## 1.2.2

## 中文

- Android 13 及以上首次打开时申请通知权限。无线调试配对时不再弹出权限请求，启动守护也不再撤销通知权限。
- 应用配置和启动守护合并为一次会话。Android 13 及以上使用免重启模式，单次应用和恢复默认也保留当前页面。旧版 Android 仍使用兼容流程。
- 移除首页“开发者选项已关闭”提示和常驻守护通知。配对通知可划掉，配置结果通知 15 秒后自动消失。可在应用内查看或停止守护。

**安装与守护**　此 APK 使用构建环境的开发签名。签名不同需先记录设置、卸载旧版并重新配对。卸载会清除应用数据。守护依赖授权会话，系统回收进程或重启后可能需要重新授权。后台长时间运行尚未经过真机验证。

## English

- On Android 13+, request notification access at first launch. Pairing no longer prompts for it and starting the guardian no longer revokes it.
- Apply settings and start monitoring in one session. On Android 13+, apply, one-time apply and restore use in-place instrumentation. Older versions retain the compatibility path.
- Remove the redundant developer-options-off message and ongoing guardian notification. Pairing notifications are dismissible and configuration results expire after 15 seconds. View or stop monitoring in the app.

**Installation and monitoring**  This APK uses the build runner’s development certificate. If signatures differ, record your settings before uninstalling, then install and pair again. Uninstalling clears app data. Process termination or reboot may require reauthorization. Long-running background monitoring has not been verified on a physical device.

## 1.2.1

- Promote the optimized build after the user's target-device functionality check. Phone-side logic matches 1.2.1-rc1; the version is now 1.2.1 (versionCode 12).
- Reduce the universal APK from approximately 30.19 MB to 6.75 MB with R8/resource shrinking and removal of obsolete code and dependencies.
- Keep Material 3, system colors, wireless pairing, full configuration protection and restore defaults.
- Isolate the JVM pairing-crypto test's host RSA provider from Robolectric's global provider ordering; restore the original provider position afterward.

## 1.2.1-rc1 (size optimization test build)

- Enable R8 and resource shrinking for release APKs; preserve shell entry names, hidden-API helpers and dynamically loaded crypto providers.
- Remove the unused legacy ADB library, UI preview dependency, standalone IMS query tool, obsolete query-only mode, duplicate status notification and unused callback.
- Reuse the shared IMS registration reader for activation polling; remove 62 unused translation keys per locale.
- Add pairing-identity and SPAKE2 smoke tests; check the optimized APK's entry names and size in CI, and retain the R8 mapping.
- Keep the Material 3 interface and existing guardian/configuration features. This RC still needs physical-device pairing, activation, developer-options-off recovery and restore regression checks before replacing 1.2.0.

## 1.2.0

- Rename to Pixel IMS; official Material 3 1.4.0, dynamic system color, light/dark mode.
- Separate status and SIM configuration, move connection/pairing into an on-demand sheet.
- Add undo/restore on the status page, including a retained-session route with developer options off.
- Fix normal guardian state appearing as endless activation loading.
- Read-only IMS state distinguishes unknown from unregistered.
- Fix paired ADB device name to Pixel IMS instead of an internal files path.
- Remove Keep SA option and its configuration key; ignore old saved values.
- Add source provenance, fork/build documentation, CI and optional external release signing.

## 1.1.7 (experimental development build)

- Guard the complete app-customized IMS/NR bundle for both initial active SIMs.
- Start protection by default after ordinary activation.
- Keep required foreground-service plumbing while suppressing drawer notifications using this app's own notification permission.

## 1.1.6 (experimental development build)

- Move retained instrumentation and foreground service into a dedicated keeper process.
- Replace the two-hour / lifetime-six-write cap with rolling rate limiting and retries.

Earlier investigative builds and device logs motivated this implementation. See README and architecture notes for current verification scope; historical claims of permanence are not carried forward.
