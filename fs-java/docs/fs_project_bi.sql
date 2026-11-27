-- MySQL dump 10.13  Distrib 8.0.42, for Linux (x86_64)
--
-- Host: wsl    Database: fs_project
-- ------------------------------------------------------
-- Server version	9.5.0

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
SET @MYSQLDUMP_TEMP_LOG_BIN = @@SESSION.SQL_LOG_BIN;
SET @@SESSION.SQL_LOG_BIN= 0;

--
-- GTID state at the beginning of the backup 
--

SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ '62aa6980-af0e-11f0-bf53-c2f7353079da:1-259764';

--
-- Table structure for table `fs_bi_cluster`
--

DROP TABLE IF EXISTS `fs_bi_cluster`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_cluster` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '集群名称',
  `engine` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '计算引擎：spark / flink',
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '连接与提交配置，JSON格式',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：1-启用，2-禁用，-1-已删除',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_name` (`name`) USING BTREE,
  KEY `idx_engine` (`engine`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC COMMENT='计算集群配置';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_jar`
--

DROP TABLE IF EXISTS `fs_bi_jar`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_jar` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `file_id` varchar(64) NOT NULL DEFAULT '' COMMENT '文件服务文件标识',
  `name` varchar(255) NOT NULL DEFAULT '' COMMENT '原始文件名',
  `bucket` varchar(128) NOT NULL DEFAULT 'fs-bi' COMMENT '文件服务存储桶',
  `filepath` varchar(1024) NOT NULL DEFAULT '' COMMENT '文件服务对象路径',
  `sha256` varchar(64) NOT NULL DEFAULT '' COMMENT '文件SHA-256',
  `size` bigint NOT NULL DEFAULT '0' COMMENT '文件大小',
  `nodes` longtext NOT NULL COMMENT 'DAG节点元数据JSON',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：1-可用，-1-已删除',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_jar_file_id` (`file_id`) USING BTREE,
  KEY `idx_jar_name` (`name`) USING BTREE,
  KEY `idx_jar_sha256` (`sha256`) USING BTREE,
  KEY `idx_jar_status_created` (`status`,`created_time`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 ROW_FORMAT=DYNAMIC COMMENT='BI自定义JAR元数据';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_dashboard`
--

DROP TABLE IF EXISTS `fs_bi_dashboard`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_dashboard` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) NOT NULL DEFAULT '' COMMENT '大屏名称',
  `content` longtext NOT NULL COMMENT '画布、组件树及数据配置 JSON',
  `template_id` int NOT NULL DEFAULT '0' COMMENT '引用的数据大屏模板',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态',
  `description` text NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_status_sort` (`status`,`sort`)
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='数据大屏';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_dashboard_template`
--

DROP TABLE IF EXISTS `fs_bi_dashboard_template`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_dashboard_template` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) NOT NULL DEFAULT '' COMMENT '模板名称',
  `content` longtext NOT NULL COMMENT '画布、样例组件及组件默认样式 JSON',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：1-启用，2-禁用，-1-已删除',
  `description` text NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_dashboard_template_name` (`name`) USING BTREE,
  KEY `idx_dashboard_template_status_sort` (`status`,`sort`)
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='数据大屏模板';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_data_api`
--

DROP TABLE IF EXISTS `fs_bi_data_api`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_data_api` (
  `id` int NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `url` varchar(2000) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `method` varchar(64) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `timeout` int NOT NULL DEFAULT '0',
  `headers` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci,
  `content_type` varchar(64) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `payload_form` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci,
  `payload_body` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci,
  `pks` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `page_request_field` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `page_size_request_field` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `page_response_field` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `page_size_response_field` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `total_response_field` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `fields` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `sort` int NOT NULL DEFAULT '0',
  `status` tinyint NOT NULL DEFAULT '0',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `created_uid` int NOT NULL DEFAULT '0',
  `created_time` bigint NOT NULL DEFAULT '0',
  `updated_uid` int NOT NULL DEFAULT '0',
  `updated_time` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_name` (`name`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb3;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_data_excel`
--

DROP TABLE IF EXISTS `fs_bi_data_excel`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_data_excel` (
  `id` int NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `pks` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `fields` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `sort` int NOT NULL DEFAULT '0',
  `status` tinyint NOT NULL DEFAULT '0',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `created_uid` int NOT NULL DEFAULT '0',
  `created_time` bigint NOT NULL DEFAULT '0',
  `updated_uid` int NOT NULL DEFAULT '0',
  `updated_time` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_name` (`name`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb3;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_data_query_log`
--

DROP TABLE IF EXISTS `fs_bi_data_query_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_data_query_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '' COMMENT '查询类型：olap-即席查询，dataset-数据集查询，theme-数据主题查询',
  `target_id` int NOT NULL DEFAULT '0' COMMENT '查询对象标识：数据主题查询为主题主键，即席查询为0',
  `target_name` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '查询对象名称：数据集名称或数据主题名称',
  `sql_text` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '实际执行的查询语句，已替换内置变量（sql为数据库保留字，故列名加_text后缀）',
  `max_rows` int NOT NULL DEFAULT '0' COMMENT '行数限制，0表示不限制',
  `timeout` int NOT NULL DEFAULT '0' COMMENT '超时时间（秒）',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：1-成功，2-失败',
  `result_code` int NOT NULL DEFAULT '0' COMMENT '业务返回码',
  `message` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '结果描述或异常信息',
  `detail` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '详细内容：失败时的异常原因（含根因）、SQL解析或数据集校验的明细',
  `row_count` bigint NOT NULL DEFAULT '0' COMMENT '返回或影响行数',
  `column_count` int NOT NULL DEFAULT '0' COMMENT '返回列数',
  `duration` bigint NOT NULL DEFAULT '0' COMMENT '耗时（毫秒）',
  `request_ip` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '' COMMENT '来源IP',
  `user_agent` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端标识',
  `request_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '请求地址',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '查询用户标识，用户名称查询时按标识填充',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '查询时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_type` (`type`) USING BTREE,
  KEY `idx_target_id` (`target_id`) USING BTREE,
  KEY `idx_created_uid` (`created_uid`) USING BTREE,
  KEY `idx_created_time` (`created_time`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=114 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_data_theme`
--

DROP TABLE IF EXISTS `fs_bi_data_theme`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_data_theme` (
  `id` int NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `content` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `labels` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `role_ids` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `sort` int NOT NULL DEFAULT '0',
  `status` tinyint NOT NULL DEFAULT '0',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `created_uid` int NOT NULL DEFAULT '0',
  `created_time` bigint NOT NULL DEFAULT '0',
  `updated_uid` int NOT NULL DEFAULT '0',
  `updated_time` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_name` (`name`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_dataset`
--

DROP TABLE IF EXISTS `fs_bi_dataset`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_dataset` (
  `id` int NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `type` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `expression` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `content` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `pks` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `partitions` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `fields` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `labels` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `role_ids` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',
  `sort` int NOT NULL DEFAULT '0',
  `status` tinyint NOT NULL DEFAULT '0',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `last_synced_time` bigint NOT NULL DEFAULT '0',
  `created_uid` int NOT NULL DEFAULT '0',
  `created_time` bigint NOT NULL DEFAULT '0',
  `updated_uid` int NOT NULL DEFAULT '0',
  `updated_time` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uniq_name` (`name`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=6 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_datasource`
--

DROP TABLE IF EXISTS `fs_bi_datasource`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_datasource` (
  `id` int NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `type` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '',
  `olapable` tinyint NOT NULL DEFAULT '0',
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `sort` int NOT NULL DEFAULT '0',
  `status` tinyint NOT NULL DEFAULT '0',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL,
  `created_uid` int NOT NULL DEFAULT '0',
  `created_time` bigint NOT NULL DEFAULT '0',
  `updated_uid` int NOT NULL DEFAULT '0',
  `updated_time` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uniq_name` (`name`) USING BTREE,
  KEY `idx_type` (`type`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=11 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_diagram`
--

DROP TABLE IF EXISTS `fs_bi_diagram`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_diagram` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '名称',
  `engine` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '计算引擎',
  `model` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '处理模式',
  `cluster_id` int NOT NULL DEFAULT '0' COMMENT '计算集群',
  `resource_amount` int NOT NULL DEFAULT '0' COMMENT '申请资源数量：Spark-cores/Flink-slots，0-由引擎决定',
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '计算规则有向无环图',
  `expression` varchar(120) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '定时调度Cron表达式',
  `schedule` tinyint NOT NULL DEFAULT '0' COMMENT '是否启用定时调度：1-是，0-否',
  `notify` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '消息通知配置',
  `auto_recover` tinyint NOT NULL DEFAULT '0' COMMENT '是否自动恢复：1-是，0-否',
  `max_retry` int NOT NULL DEFAULT '0' COMMENT '自动恢复最大次数',
  `checkpoint_enabled` tinyint NOT NULL DEFAULT '0' COMMENT '是否显式启用检查点：1-是，0-否',
  `checkpoint_mode` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT 'EXACTLY_ONCE' COMMENT '检查点语义：EXACTLY_ONCE / AT_LEAST_ONCE',
  `checkpoint_path` varchar(1024) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '流式任务持久化检查点目录',
  `checkpoint_interval` int NOT NULL DEFAULT '0' COMMENT '检查点间隔，单位毫秒',
  `checkpoint_timeout` int NOT NULL DEFAULT '600000' COMMENT '单次检查点超时，单位毫秒',
  `checkpoint_min_pause` int NOT NULL DEFAULT '0' COMMENT '两次检查点最小间隔，单位毫秒',
  `checkpoint_max_concurrent` int NOT NULL DEFAULT '1' COMMENT '最大并发检查点数',
  `checkpoint_tolerable_failures` int NOT NULL DEFAULT '0' COMMENT '容忍连续检查点失败次数',
  `checkpoint_retention` varchar(64) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT 'RETAIN_ON_CANCELLATION' COMMENT '外部化检查点保留策略',
  `checkpoint_unaligned` tinyint NOT NULL DEFAULT '0' COMMENT '是否启用非对齐检查点：1-是，0-否',
  `checkpoint_max_retained` int NOT NULL DEFAULT '1' COMMENT '最大保留检查点数',
  `checkpoint_interval_during_backlog` int NOT NULL DEFAULT '0' COMMENT '积压期间检查点间隔，单位毫秒',
  `last_time` bigint NOT NULL DEFAULT '0' COMMENT '最近调度时间',
  `next_time` bigint NOT NULL DEFAULT '0' COMMENT '下次调度时间',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_engine` (`engine`) USING BTREE,
  KEY `idx_model` (`model`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=10 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_job`
--

DROP TABLE IF EXISTS `fs_bi_job`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_job` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `diagram_id` int NOT NULL DEFAULT '0' COMMENT '编排流程',
  `cluster_id` int NOT NULL DEFAULT '0' COMMENT '计算集群',
  `deployment_id` int NOT NULL DEFAULT '0' COMMENT '流式部署',
  `attempt_no` int NOT NULL DEFAULT '0' COMMENT '部署内运行序号',
  `parent_job_id` int NOT NULL DEFAULT '0' COMMENT '恢复来源运行',
  `request_id` varchar(64) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL COMMENT '幂等提交标识',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '作业名称',
  `engine` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '计算引擎',
  `model` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '处理模式',
  `trigger_type` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '触发方式：manual / schedule / debug / recover',
  `job_id` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '远程作业标识',
  `state` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '运行状态',
  `retry` int NOT NULL DEFAULT '0' COMMENT '已自动恢复次数',
  `auto_recover` tinyint NOT NULL DEFAULT '0' COMMENT '是否启用自动恢复：1-是，0-否',
  `notified` tinyint NOT NULL DEFAULT '0' COMMENT '是否已发送预警：1-是，0-否',
  `alarm` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '预警信息',
  `data` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '运行参数',
  `content` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '编排快照',
  `outputs` longtext CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '调试输出结果',
  `result` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '提交/状态原始结果',
  `checkpoint_path` varchar(1024) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '最近可用检查点或恢复点',
  `checkpoint_time` bigint NOT NULL DEFAULT '0' COMMENT '最近检查点完成时间',
  `start_time` bigint NOT NULL DEFAULT '0' COMMENT '开始时间',
  `end_time` bigint NOT NULL DEFAULT '0' COMMENT '结束时间',
  `synced_time` bigint NOT NULL DEFAULT '0' COMMENT '最近远程状态同步时间',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_diagram_id` (`diagram_id`) USING BTREE,
  KEY `idx_cluster_id` (`cluster_id`) USING BTREE,
  KEY `idx_deployment_id` (`deployment_id`) USING BTREE,
  KEY `idx_parent_job_id` (`parent_job_id`) USING BTREE,
  KEY `idx_state` (`state`) USING BTREE,
  KEY `idx_start_time` (`start_time`) USING BTREE,
  UNIQUE KEY `uk_request_id` (`request_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC COMMENT='计算作业运行记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_deployment`
--

DROP TABLE IF EXISTS `fs_bi_deployment`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_deployment` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `diagram_id` int NOT NULL DEFAULT '0' COMMENT '编排流程',
  `cluster_id` int NOT NULL DEFAULT '0' COMMENT '计算集群',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '部署名称',
  `engine` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '计算引擎',
  `model` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '处理模式',
  `desired_state` varchar(32) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT 'STOPPED' COMMENT '管控状态：RUNNING-在管控列表，STOPPED-已移出',
  `active_job_id` int NOT NULL DEFAULT '0' COMMENT '当前活动运行',
  `last_job_id` int NOT NULL DEFAULT '0' COMMENT '最近运行',
  `checkpoint_path` varchar(1024) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '持久化检查点目录',
  `checkpoint_interval` int NOT NULL DEFAULT '0' COMMENT '检查点间隔，单位毫秒',
  `last_sync_time` bigint NOT NULL DEFAULT '0' COMMENT '最近对账时间',
  `last_error` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '最近错误',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_diagram_cluster` (`diagram_id`,`cluster_id`) USING BTREE,
  KEY `idx_desired_state` (`desired_state`) USING BTREE,
  KEY `idx_active_job_id` (`active_job_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC COMMENT='流式计算部署';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_matrix`
--

DROP TABLE IF EXISTS `fs_bi_matrix`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_matrix` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '名称',
  `dataset_id` int NOT NULL DEFAULT '0' COMMENT '引用数据集',
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '矩阵配置项',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_dataset_id` (`dataset_id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `fs_bi_visualize`
--

DROP TABLE IF EXISTS `fs_bi_visualize`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `fs_bi_visualize` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '名称',
  `type` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL DEFAULT '' COMMENT '类型',
  `dataset_id` int NOT NULL DEFAULT '0' COMMENT '引用数据集',
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '报表配置项',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态',
  `description` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci NOT NULL COMMENT '描述',
  `created_uid` int NOT NULL DEFAULT '0' COMMENT '创建者',
  `created_time` bigint NOT NULL DEFAULT '0' COMMENT '创建时间',
  `updated_uid` int NOT NULL DEFAULT '0' COMMENT '修改者',
  `updated_time` bigint NOT NULL DEFAULT '0' COMMENT '修改时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_dataset_id` (`dataset_id`) USING BTREE,
  KEY `idx_type` (`type`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb3 ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
SET @@SESSION.SQL_LOG_BIN = @MYSQLDUMP_TEMP_LOG_BIN;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

-- Dump completed on 2026-11-03  9:14:05
