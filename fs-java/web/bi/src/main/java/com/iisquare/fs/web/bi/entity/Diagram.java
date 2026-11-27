package com.iisquare.fs.web.bi.entity;

import lombok.*;
import org.hibernate.annotations.DynamicInsert;
import org.hibernate.annotations.DynamicUpdate;

import jakarta.persistence.*;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@DynamicInsert
@DynamicUpdate
public class Diagram {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    @Column
    private String name;
    @Column
    private String engine; // 计算引擎
    @Transient
    private String engineText;
    @Column
    private String model; // 处理模式
    @Transient
    private String modelText;
    @Column
    private Integer clusterId; // 计算集群
    @Transient
    private String clusterIdName;
    @Column
    private Integer resourceAmount; // 申请资源数量：Spark-cores / Flink-slots，0-由引擎决定
    @Column
    private String content;
    @Column
    private String expression; // 定时调度Cron表达式
    @Column
    private Integer schedule; // 是否启用定时调度，1-启用，0-禁用
    @Column
    private String notify; // 消息通知配置
    @Column
    private Integer autoRecover; // 是否自动恢复，1-是，0-否
    @Column
    private Integer maxRetry; // 自动恢复最大次数
    @Column
    private Integer checkpointEnabled; // 是否显式启用检查点
    @Column
    private String checkpointMode; // EXACTLY_ONCE / AT_LEAST_ONCE
    @Column
    private String checkpointPath; // 流式任务持久化检查点目录
    @Column
    private Integer checkpointInterval; // 检查点间隔，单位毫秒
    @Column
    private Integer checkpointTimeout; // 单次检查点超时，单位毫秒
    @Column
    private Integer checkpointMinPause; // 两次检查点最小间隔，单位毫秒
    @Column
    private Integer checkpointMaxConcurrent; // 最大并发检查点数
    @Column
    private Integer checkpointTolerableFailures; // 容忍连续失败次数
    @Column
    private String checkpointRetention; // 外部化检查点保留策略
    @Column
    private Integer checkpointUnaligned; // 是否启用非对齐检查点
    @Column
    private Integer checkpointMaxRetained; // 最大保留检查点数
    @Column
    private Integer checkpointIntervalDuringBacklog; // 积压期间检查点间隔
    @Column
    private Long lastTime; // 最近调度时间
    @Column
    private Long nextTime; // 下次调度时间
    @Column
    private Integer sort;
    @Column
    private Integer status;
    @Transient
    private String statusText;
    @Column
    private String description;
    @Column
    private Long createdTime;
    @Column
    private Integer createdUid;
    @Transient
    private String createdUidName;
    @Column
    private Long updatedTime;
    @Column
    private Integer updatedUid;
    @Transient
    private String updatedUidName;

}
