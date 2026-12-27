# 02 输入通道只服务创建线程

**决策：** ADR-0069 决定 2

## 问题

`HostMain` 对非服务线程返回 EOF，`StdinChannel.fetch` 把它当成通道真实 EOF 并置 `ended = true`；残留线程在后续运行中动态读到新 `System.in` 时，真正的主线程随后静默拿到 null。

## 验收

- `StdinChannel` 记下 owner 线程；非 owner 的 `read` 返回 -1，不调用 `answer`、不改变 `ended`/缓冲；`available` 返回 0。
- `HostMain` 的 `serveThread` 闸门保留。
- 更新 `StdinChannelTest`：外来线程 EOF 不询问窗口，owner 仍能读到下一行。
