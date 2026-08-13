/**
 * <h1>上下文管理与压缩包</h1>
 *
 * <p>该包负责把完整会话记录转换成一次模型调用可接受的有限上下文。
 * 它不会删除或覆盖权威会话记录，而是生成可重建的结构化 checkpoint，
 * 再临时装配本次发送给模型的消息列表。</p>
 *
 * <h2>核心调用链</h2>
 * <pre>
 * Agent.processUserMessage()
 *      │ 追加 user / assistant / tool 到完整 transcript
 *      ▼
 * ContextManager.assemble()                 对外核心编排
 *      ├─ TurnGrouper.group()                包内：保护完整 turn 与工具调用链
 *      ├─ TokenEstimator                     策略：估算消息与工具定义 token
 *      │    └─ CharacterTokenEstimator       包内默认实现
 *      ├─ CheckpointSummarizer.summarize()   策略：生成 checkpoint 候选
 *      │    └─ CompressionService            包内 LLM 实现
 *      └─ ContextAssemblyResult              返回本次临时模型请求视图
 * </pre>
 *
 * <h2>对外与内部边界</h2>
 * <ul>
 *   <li><b>对外门面：</b>{@link com.skcto.hermes.compress.ContextManager}、
 *       {@link com.skcto.hermes.compress.ContextAssemblyResult}、
 *       {@link com.skcto.hermes.compress.ContextWindowExceededException}</li>
 *   <li><b>可替换策略：</b>{@link com.skcto.hermes.compress.TokenEstimator}、
 *       {@link com.skcto.hermes.compress.CheckpointSummarizer}</li>
 *   <li><b>包内实现：</b>{@code CompressionService}、{@code CharacterTokenEstimator}、
 *       {@code TurnGrouper}、{@code ConversationTurn}</li>
 *   <li><b>旧版兼容：</b>{@link com.skcto.hermes.compress.ContextCompressor}、
 *       {@link com.skcto.hermes.compress.ChatSummarizer}，新代码不应继续依赖</li>
 * </ul>
 *
 * <h2>结构原则</h2>
 * <p>当前类型数量不多，保持单一扁平包比拆成 {@code api/impl/token/turn} 多个小包更容易阅读。
 * 接口和实现只在确有替换价值的两个点分离：checkpoint 摘要和 token 估算；
 * 具体实现与 turn 辅助类型使用包级可见性，避免扩大公共 API。</p>
 */
package com.skcto.hermes.compress;