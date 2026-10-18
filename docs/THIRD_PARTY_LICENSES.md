# 第三方组件与许可声明

本应用以二进制形式打包了下列第三方组件。所有组件均以其原始形式使用，未修改其源码。

## 7-Zip-JBinding-4Android 16.02-2.03

- **用途**：解压 RAR5（WinRAR 5.0 及以上版本的默认格式）以及带密码 / 加密头的 RAR 压缩包。
- **位置**：`app/libs/7-Zip-JBinding-4Android-16.02-2.03.aar`
  - 内含 `lib7-Zip-JBinding.so`（arm64-v8a / armeabi-v7a / x86_64）
  - 解析入口：`com.tools.cnc.core.archive.SevenZipHandler`
- **来源**：<https://github.com/omicronapps/7-Zip-JBinding-4Android>
- **上游**：7-Zip-JBinding <https://sevenzipjbind.sourceforge.net/>，内置 7-Zip 16.02
- **许可**：
  - 7-Zip-JBinding 封装层：**LGPL-2.1**
  - 7-Zip 本体：**GNU LGPL + unRAR license**
  - unRAR license 允许在任意程序中用于解压 RAR，但**禁止**用其源码开发 RAR 兼容的压缩实现。本应用只做解压，未提供 RAR 压缩功能。
- **合规方式**：以动态链接（`.so`）方式使用，未修改、未静态链接；本文件与 `license` 文本随应用仓库一并分发。

## junrar 7.5.5

- **用途**：解压 RAR4（纯 Java 实现，无 native 依赖）
- **来源**：<https://github.com/junrar/junrar>
- **许可**：Apache License 2.0

## zip4j 2.11.5

- **用途**：ZIP 压缩 / 解压，AES-256 加密与解密
- **来源**：<https://github.com/srikanth-lingala/zip4j>
- **许可**：Apache License 2.0

## 其它

- AndroidX / Material Components：Apache License 2.0
- zxing core（二维码编解码）：Apache License 2.0
- CameraX（扫码预览）：Apache License 2.0

如对外分发 APK，请随包保留本文件；LGPL 组件如需替换版本，只需替换 `app/libs` 下的 AAR 即可。
