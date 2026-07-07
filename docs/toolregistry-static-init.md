# ToolRegistry 静态初始化重构

## 变更概述

将工具注册逻辑从外部 `initialize()` 方法移入 `ToolRegistry` 私有构造器，利用 JVM 类加载机制保证单例初始化完成后再被使用。

## 改动文件

### `tool/ToolRegistry.java`

- **私有构造器**：直接在构造器内调用 `FileTool.registerTo(this)` 和 `MemoryTool.registerTo(this)`
- **删除** `initialize()` 静态方法（原调用者不再需要手动初始化）

```java
// 改动前
private ToolRegistry() {
    // 私有构造函数，防止外部实例化
}
public static void initialize(){
    FileTool.registerTo(instance);
    MemoryTool.registerTo(instance);
}

// 改动后
private ToolRegistry() {
    FileTool.registerTo(this);
    MemoryTool.registerTo(this);
}
```

### `agent/Agent.java`

- 删除 `initializeTools()` 私有方法
- 构造器简化为直接调用 `buildToolsDefinition()`

```java
// 改动前
public Agent(HermesConfig config) {
    this.config = config;
    this.modelClient = new ModelClient(config);
    initializeTools();
}
private void initializeTools() {
    ToolRegistry.initialize();
    toolsDefinition = buildToolsDefinition();
}

// 改动后
public Agent(HermesConfig config) {
    this.config = config;
    this.modelClient = new ModelClient(config);
    this.toolsDefinition = buildToolsDefinition();
}
```

## 优点

| 维度 | 说明 |
|---|---|
| **时序安全** | `getInstance()` 返回的单例一定是已初始化完毕的状态，彻底消除"拿到单例后才调用 initialize"的时序问题 |
| **线程安全** | JVM 保证类的静态初始化只执行一次，无需额外的同步锁 |
| **调用者简化** | Agent 及其他调用方不需要关心初始化顺序，拿到即用 |
| **封装性** | 工具注册是 `ToolRegistry` 自身职责，不应暴露给外部调用者决定何时初始化 |
