// 依赖示例：@file:DependsOn 里的坐标在首次运行时优先经阿里云镜像解析，失败时回退 Maven Central（ADR-0074），
// 之后从本机 Maven 仓库（~/.m2）读缓存；Reset 不会清掉它。
@file:DependsOn("org.apache.commons:commons-lang3:3.17.0")

import org.apache.commons.lang3.StringUtils

val steps = listOf("dependency", "resolved", "and", "cached")
println(StringUtils.join(steps, "-"))
steps.size
