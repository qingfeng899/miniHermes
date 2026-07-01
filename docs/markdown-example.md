# Markdown 语法示例

> 本文件是一个纯 Markdown 示例，用于演示常用语法。可直接在 GitHub、VS Code 预览或任意 Markdown 渲染器中查看效果。

---

## 1. 文本格式化

**粗体文本** 用双星号包裹

*斜体文本* 用单星号包裹

~~删除线~~ 用双波浪线包裹

`行内代码` 用反引号包裹

---

## 2. 标题层级

```markdown
# 一级标题
## 二级标题
### 三级标题
#### 四级标题
##### 五级标题
###### 六级标题
```

---

## 3. 列表

### 无序列表

- 第一项
- 第二项
  - 嵌套子项 A
  - 嵌套子项 B
- 第三项

### 有序列表

1. 安装 JDK 21
2. 配置环境变量
3. 运行项目

### 任务列表

- [x] 完成配置模块
- [x] 完成 HTTP 通信模块
- [ ] 实现工具调度器
- [ ] 编写单元测试

---

## 4. 链接与图片

[访问 Anthropic 官网](https://www.anthropic.com)

![示例图片](https://via.placeholder.com/300x150)

---

## 5. 代码块

```java
public class Hello {
    public static void main(String[] args) {
        System.out.println("Hello, Hermes!");
    }
}
```

```yaml
server:
  port: 8080
  host: localhost
```

---

## 6. 表格

| 模块 | 文件 | 状态 |
|------|------|------|
| 配置 | `HermesConfig.java` | 已完成 |
| HTTP | `ModelClient.java` | 已完成 |
| 工具 | `ToolEntry.java` | 开发中 |
| 会话 | `Session.java` | 已完成 |

---

## 7. 引用

> 工欲善其事，必先利其器。
>
> —— 《论语》

---

## 8. 分隔线

---

## 9. 换行技巧（与 renderBlock 相关）

### ❌ 不加空格的换行

```markdown
- 第一行内容
第二行内容
```

渲染后"第二行内容"会**脱离列表项**，变成独立段落。

### ✅ 加空格的换行（惰性续行）

```markdown
- 第一行内容
 第二行内容
```

渲染后"第二行内容"仍然属于同一个列表项，被正确缩进合并。

> 这正是 `renderBlock()` 中 `replace("\n", "\n ")` 的作用：
> 确保多行记忆条目在 Markdown 渲染时不会跳出列表项。

---

## 10. 提示框（GitHub 风格）

> [!NOTE]
> 这是一个普通提示信息。

> [!WARNING]
> 这是一个警告信息，请注意风险。

> [!TIP]
> 这是一个小技巧。

---

## 11. 完整示例：记忆块渲染效果

以下模拟 `renderBlock("user", entries)` 的输出。

---

### 原始文本（Markdown 源码）

````markdown
## User Memory

- 用户偏好暗色终端主题
- 主要使用 Java 21 开发，启用 preview 特性
- 项目构建工具为 Maven 3.6+
- 多行条目示例：
 用户是高级后端工程师，
 擅长并发编程与 JVM 性能调优
````

---

### 渲染后效果

## User Memory

- 用户偏好暗色终端主题
- 主要使用 Java 21 开发，启用 preview 特性
- 项目构建工具为 Maven 3.6+
- 多行条目示例：
 用户是高级后端工程师，
 擅长并发编程与 JVM 性能调优

---

### ❌ 对比：如果不加空格（去掉 `\n ` 的 replace）

````markdown
## User Memory

- 用户偏好暗色终端主题
- 主要使用 Java 21 开发，启用 preview 特性
- 项目构建工具为 Maven 3.6+
- 多行条目示例：
用户是高级后端工程师，
擅长并发编程与 JVM 性能调优
````

渲染后效果（注意最后两行脱离了列表项）：

## User Memory

- 用户偏好暗色终端主题
- 主要使用 Java 21 开发，启用 preview 特性
- 项目构建工具为 Maven 3.6+
- 多行条目示例：

用户是高级后端工程师，
擅长并发编程与 JVM 性能调优

> 可以看到，缺少行首空格后，最后两行"逃逸"出了列表项，变成了独立的正文段落。
> 这就是 `replace("\n", "\n ")` 存在的全部意义。

---

*本文件仅作教学演示用途。*
