# 跨境售后政策问答助手

输入站点、订单日期和问题，服务先挑出当时生效的售后政策，再查找相关条款。项目提供浏览器演示、Markdown 政策导入、离线检索、可选语义检索与模型问答、引用校验和评测。无需模型密钥也可以体验完整的证据查找流程。

## 先看一个例子

示例问题为「可以在多少天内退货？」。相同问题分别用这三组条件查询，结果应该不同。

| 站点 | 订单日期 | 预期证据 | 原文中的期限 |
| --- | --- | --- | --- |
| UK | 2026-06-30 | `uk-v1-return` | 14 天 |
| UK | 2026-07-01 | `uk-v2-return` | 30 天 |
| DE | 2026-07-01 | `de-v2-return` | 21 天 |

这些是教学用的模拟政策。核心问题是**如何选对站点和政策版本，再回答用户的问题**。单靠文字相似度，三条退货政策都可能被检索到。

## 当前功能与技术

- **范围过滤**　用站点和订单日期限制候选政策。生效日含当天，失效日不含当天。
- **条款检索**　先过滤站点和日期。默认按关键词匹配，配置嵌入模型后使用向量余弦相似度，异常或没有可信命中时回退到关键词。最多返回三条证据。
- **文档维护**　从界面导入 Markdown。按二级标题切条款，支持标注页码和关键词。数据保存到本地 JSON，重启仍可查询。同站点拒绝生效区间重叠的版本。
- **证据展示**　返回原文、版本、文档名和条款 ID；有页码的条款同时展示页码。内置条款全部为模拟数据。
- **可选模型问答**　把问题和命中片段交给兼容 Chat Completions API 的模型。后端只采信本次检索结果里存在的引用 ID。
- **回退**　无适用政策或条款时提示复核。模型不可用或引用校验失败时，退回原文证据展示。

本地版使用 Java 17、Spring Boot、Spring MVC 和 Jackson。语义检索使用兼容 Embeddings API 与内存向量缓存。PDFBox 自动解析和 pgvector 持久化向量是后续扩展。

## 在 Windows 上跑起来

克隆仓库后，在 `after-sales-rag` 目录打开 PowerShell。确认 Maven 使用 Java 17。若默认 Java 版本较低，可以在当前终端切换：

```powershell
$env:JAVA_HOME = 'C:/path/to/jdk-17'
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
mvn -version
```

把路径改成你的 JDK 17 安装路径。

如果使用含演示 JAR 的学习包，可以直接运行：

```powershell
java -jar demo/after-sales-rag-0.1.0.jar
```

修改源码后重新构建：

```powershell
mvn -DskipTests package
java -jar target/after-sales-rag-0.1.0.jar
```

打开 [本地演示页](http://127.0.0.1:8080)，直接使用页面上的示例问题。默认只监听本机回环地址。若 8080 已被使用，可传入 `--server.port=8081`，并按实际端口访问。

也可以直接调用接口：

```powershell
$body = @{ site = 'UK'; orderDate = '2026-07-01'; question = '可以在多少天内退货？' } | ConvertTo-Json
$request = @{
    Uri = 'http://127.0.0.1:8080/api/ask'
    Method = 'Post'
    ContentType = 'application/json; charset=utf-8'
    Body = [Text.Encoding]::UTF8.GetBytes($body)
}
Invoke-RestMethod @request
```

| 接口 | 用途 |
| --- | --- |
| `GET /` | 浏览器交互页。 |
| `GET /api/sites` | 返回样例站点列表。 |
| `POST /api/ask` | 接收 `site`、`orderDate`、`question`。输出状态、回答、原因和引用。 |
| `POST /api/policies/import` | 导入一个站点的完整版本，字段为 `site`、`version`、`source`、`validFrom`、`validUntil`、`markdown`。 |

结果状态有三种。`EVIDENCE_ONLY` 表示展示原文，`ANSWERED` 表示模型回答且至少有一个有效引用，`REVIEW` 表示需人工确认。模型输出格式错误时，仍会保留原文证据。

## 导入自己的模拟政策

在演示页展开「导入 Markdown 政策」。站点、版本、生效区间和文档名填在表单里，Markdown 区域按以下格式写。每个二级标题都生成一个条款，`page` 可省略，`keywords` 可用逗号分隔。省略关键词时用标题作为关键词。

```markdown
## 普通退货
page: 3
keywords: 退货,期限,多久
从订单日期起 21 个自然日内，可提交普通退货申请。
```

同一站点和版本重新导入会整体替换该版本。生效日包含在内，失效日不包含，区间重叠返回 HTTP 409。默认数据路径为 `data/policies.json`，可用 `POLICY_DATA_FILE` 指定。如需回到原始样例，启动时把变量指向一个尚不存在的新文件。

## 接入模型

先用无密钥模式跑通。需要生成自然语言回答时，把下面的地址与模型名换成你自己的服务配置，然后重启 Java 进程。地址指向 API 根路径，代码会追加 `/chat/completions`。本机兼容服务和远程兼容服务都通过同一配置接入。

```powershell
$env:POLICY_MODEL_BASE_URL = 'http://127.0.0.1:11434/v1'
$env:POLICY_MODEL_NAME = '换成已安装的模型名'
# 可选。设置后使用向量相似度检索，留空则仅使用关键词。
$env:POLICY_EMBEDDING_MODEL = '换成已安装的嵌入模型名'
# 使用要求身份验证的服务时，在当前终端设置 POLICY_MODEL_API_KEY。
java -jar target/after-sales-rag-0.1.0.jar
```

启用嵌入时会调用 `/embeddings`，只向量化适用版本的条款。HTTP 响应头 `X-Policy-Retrieval` 会显示 `SEMANTIC`、`KEYWORD`、`KEYWORD_FALLBACK` 或 `SCOPE`。0.50 是示例相似度阈值，真实数据需要重新评测。接入远程模型时，本次问题与所需政策片段会发送到配置的服务，学习时使用模拟数据。

## 代码阅读顺序

```text
after-sales-rag/
  README.md
  pom.xml
  scripts/smoke.py                  启动打包应用，检查 HTTP API 和模拟模型
  scripts/evaluate.py               用标准问题检查证据与人工复核
  evaluation/cases.json             8 条标准用例
  src/main/java/dev/study/policy/
    PolicyApplication.java        Spring Boot 入口
    PolicyController.java         参数校验、API 响应、回退分支
    PolicyCatalog.java            Markdown 解析、版本校验与持久化
    PolicySearch.java             日期与站点过滤、关键词排序
    ModelAnswerer.java            向量检索、模型调用与引用校验
  src/main/resources/
    policies.json                 两站点、两版本、两个主题的样例语料
    static/index.html             同源测试页面
  src/test/java/                  Web 接口与引用校验测试
```

一次请求的顺序是 **输入校验 → 版本过滤 → 条款排序 → 可选模型生成 → 引用 ID 校验 → 渲染证据**。页码和原文由查询结果回填，模型只返回条款 ID。一个 ID 属于候选集合，只能证明引用存在；答案与条款是否一致还需通过评测确认。

## 怎么验证

```powershell
mvn test
# 也可以先打包，再通过 Python 3 运行端到端检查。
mvn -DskipTests package
python scripts/smoke.py
```

烟测会自动启动和退出两个本地应用实例，覆盖静态首页、日期边界、站点隔离、无答案、政策失效、非法站点、生成回答和虚构引用回退。模型调用用本地模拟服务，可以复现通过与失败两种路径。停在失败时查看 `target/smoke-app.log`。

烟测也会验证 Markdown 导入、持久化重启、版本冲突和语义检索。服务启动后可以单独运行 `python scripts/evaluate.py`，它逐条报告期望证据是否命中、是否按预期复核。模型答案是否得到原文支持仍需人工核对。

实际学习时再准备 20 条标准问题。给每条记录输入、预期条款 ID、预期结论、是否应人工确认。可以按下表统计，所有结果用你自己运行的记录填写。

| 指标 | 怎么算 |
| --- | --- |
| 条款命中率 | 有标准条款的用例中，检索结果包含该条款的比例。 |
| 引用支持率 | 已回答的用例中，人工核对引用原文能支持结论的比例。 |
| 拒答正确率 | 应人工确认的用例里，系统确实提示人工确认的比例。 |
| 错站点或版本数 | 所有用例里引用不属于指定站点或日期的次数。 |

## 寒假学习顺序

1. **第一周：跑通并自己改一遍。** 跟着 `PolicyController` 追一笔请求，给 `policies.json` 加一条模拟规则和一个测试。先不要接模型，确保站点和日期条件准确。
2. **第二周：接模型，验证引用边界。** 用配置好的兼容服务跑三种请求：证据充分、缺少证据、模型返回错误引用。记录 HTTP 响应，看哪些责任在检索层、生成层、引用校验层。
3. **第三周：迁移到向量检索。** 用 PDFBox 将文本版 PDF 逐页读出，再按条款切分，保留站点、版本、生效区间、页码。接入 Spring AI 和 pgvector 时保留现有输入与返回结构，用相同样例对比关键词和向量两套检索。两个版本都必须先限制站点和日期。
4. **第四周：做对照实验和演示。** 记录加日期限定前后各错了几题，再录一个短演示：切换站点、跨过生效日、询问无依据问题。写下一个仍需人工确认的问题及原因。

## 面试怎么介绍

- **业务目标**　客服可能拿着旧政策回答当前订单。这个系统先确定对哪个站点和日期生效，再返回附原文的结果。
- **技术选择**　先做容易测量的关键词基线，保持 API 稳定后再替换检索层。说明切分、元数据过滤和答案引用分别解决什么问题。
- **故障示例**　用一个错版本或虚构引用的样例，沿着过滤、检索、生成和校验逐层排查。带一份改进前后的评测结果，以及一个仍需人工确认的案例。

## GitHub 和文档参考

本项目使用 [MIT 许可证](LICENSE)。以下仓库和文档可用于继续学习：

- **本项目**　[Spring AI](https://github.com/spring-projects/spring-ai) 用于模型与检索集成，[pgvector](https://github.com/pgvector/pgvector) 用于 PostgreSQL 向量存储。[PDFBox 文档读取](https://docs.spring.io/spring-ai/reference/integrations/document-readers/pdf.html) 和 [pgvector 元数据过滤](https://docs.spring.io/spring-ai/reference/integrations/vector-stores/pgvector.html) 对应第三周的扩展。
- **另一个项目**　[LiteLLM](https://github.com/BerriAI/litellm) 可以参考模型接入、流式响应和用量记录，[Kong Gateway](https://github.com/Kong/kong) 可以参考网关结构。简历中的多模型网关是计划用 Java 自己实现的学习项目。

应用默认只监听本机，用于学习和演示。已忽略构建产物、模型密钥文件和本地导入数据。使用真实政策前，应先确定访问权限、数据保留和人工复核流程。
