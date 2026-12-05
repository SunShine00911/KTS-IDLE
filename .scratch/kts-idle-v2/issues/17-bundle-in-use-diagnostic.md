# 17: bundle 对占用构建输出的进程给出可读诊断

**What to build:** `:distribution:bundle` 在清不掉输出目录时，直接说明「有进程占用」，而不是让 `copyRecursively` 抛一个 `FileAlreadyExistsException`。

**Blocked by:** —

**Status:** done

## 为什么单独一单

`root.deleteRecursively()` 的返回值被丢掉。上一轮 bundle 留下的 JVM（跑的是 `distribution/build` 里的应用）占着 `lib/*.jar` 时，删除静默失败，错误直到后面的 `copyTo` 才炸出来，信息是 `FileAlreadyExistsException ... failed to delete`——指向一个已经存在的文件，而不是「谁占着它」。反复验收的人每次都要重新推断一遍。

## 任务

- [x] 删除后检查返回值与目录是否真的没了；失败时 `GradleException`，文案给出方向：从该目录启动的启动包还在跑，或 `javaw.exe`/`java.exe` 未退出。
- [x] 错误里带上绝对路径，便于直接去任务管理器核对。
- [x] 只改诊断，不改 bundle 的任何产物与顺序。

## 验收

- [x] 打包一次后用独占句柄占住 `lib/` 里的一个 jar，再跑 `:distribution:bundle`：失败信息是那句可读的诊断，不是 `FileAlreadyExistsException`。
- [x] 释放句柄后重跑：`SELFTEST OK`，产物不变。

## Comments

**`deleteRecursively()` 的失败形态就是「返回 false」，不抛异常。** 所以原来的 `root.deleteRecursively()` 看起来像一句清理，实际是一句「试试看」；错误要等到 `copyTo` 才出现，而那时的信息指向残留文件本身。

**复现方式：独占句柄比启动真 GUI 更可控。** `[System.IO.File]::Open($jar, 'Open', 'Read', 'None')` 把共享模式设成 None，Windows 随即拒绝删除该文件——不需要拉起一个窗口再想办法杀掉它。实测输出：

```
> 无法清空 D:\PROJECTS\KTS_IDLE\distribution\build\bundle\kts-idle：目录仍被占用。
  最常见的原因是上一轮从该目录启动的 kts-idle 还在运行（bin\kts-idle.bat 拉起的 javaw.exe），
  占着 lib 下的 jar。先关掉它（或 taskkill /F /IM javaw.exe），再重跑这个任务。
```

**踩了一个 Kotlin 的坑：KDoc 里的 `/*` 会开启嵌套注释。** 注释里写 `lib/*.jar`，Kotlin 支持块注释嵌套，于是那个 `/*` 让注释一直延续下去，把紧随其后的函数连同 `sha256`/`hashInto` 一起吞掉，报出来的却是「Unresolved reference: clearBundleDir」——错误指向调用点，病因在一行文档注释里。改成「the jars under `lib`」。

**验证顺序**：占住 jar → 删 `bundle-manifest.txt` 让任务 out-of-date（否则 Gradle 直接 `UP-TO-DATE`，根本不会进 `doLast`）→ `bundle` 失败并打印上面的文案 → 放开句柄 → `:distribution:bundle :distribution:checkBundle` → `SELFTEST OK`。
