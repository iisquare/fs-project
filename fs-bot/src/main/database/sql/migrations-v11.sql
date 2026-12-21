-- v10 -> v11：项目增加「记忆」字段（长期记忆）
-- 说明：项目配置里给长期记忆单独留一格，跟系统提示词分开写；
-- 每轮对话把它作为提示词的一段（# 记忆）追加在系统提示词之后、本机说明之前一起下发，
-- 这一版只加列，升级后行为与升级前一致（老库一律补空串，不下发这一段）。
-- （模型用 memory 工具的 write 写这一格是后来加上的，见 docs/development-reference.md 的「长期记忆」一条。）

ALTER TABLE projects ADD COLUMN memory TEXT DEFAULT '';
