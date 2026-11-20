# WordPress 正文离线提取

从旧站 MySQL 导出读取作品、页面、论坛、商品介绍和评论。输出用于内容迁移，保留来源 ID、发布状态、父子关系、署名、分类、标签及媒体引用。源附件地址、访问范围和正文分开保存。历史修订、回收站和站点配置的跳过数量见 `summary.json`。账号、账务和私信沿用各自的迁移流程。

需要 Python 3.10 以上、lxml、Java 21，以及已编译的后端原生内容净化器。在后端仓库根目录执行以下命令，最后一个参数指定新的输出目录。

```powershell
mvn -pl euframe-content,euframe-forum,euframe-interaction -am compile
python -B -X utf8 scripts/wordpress-content/extract.py ../db-export/euframe_2026-11-18_00-38-52_mysql_data_FJbfC.sql ../db-export/native-content
python -B -m unittest discover -s scripts/wordpress-content
```

`content.jsonl` 每行是一条记录。下载组件转换为附件引用，折叠和防剧透转换成原生阅读标记，署名和有用的来源链接保留。游戏的宣传顺序和封面引用来自原帖配置。只有整节纯截图都能以精确附件身份对应已展示素材时，才移除该节。带操作说明、图注或独立链接的插图继续保留。安装包的展示文件名与平台信息在提取时整理，储存地址保留原值。

`attachments.jsonl` 保存本次内容所引用附件的来源 ID、地址、标题和 MIME 类型。来源 ID 用于导入时映射到新系统的资产和访问条件。提取本身不发布内容。每段富文本使用与相应后端业务相同的净化器，写入前校验再次净化得到相同 HTML。全部通过后一次性生成输出目录。`summary.json` 保存来源 SQL 和结果文件的 SHA-256、条数与清理统计。
