package com.iisquare.fs.web.bi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicInsert;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 流式计算部署。
 *
 * Deployment 表示需要长期存在的逻辑任务，Job 表示一次实际运行实例。
 * desiredState=RUNNING 表示任务在管控列表；STOPPED 表示手动取消或移出管控。
 * 实际状态始终以关联运行实例和远程对账结果为准。
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@DynamicInsert
@DynamicUpdate
public class Deployment {

    public static final String DESIRED_RUNNING = "RUNNING";
    public static final String DESIRED_STOPPED = "STOPPED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    @Column
    private Integer diagramId;
    @Column
    private Integer clusterId;
    @Column
    private String name;
    @Column
    private String engine;
    @Column
    private String model;
    @Column
    private String desiredState;
    @Column
    private Integer activeJobId;
    @Column
    private Integer lastJobId;
    @Column
    private String checkpointPath;
    @Column
    private Integer checkpointInterval;
    @Column
    private Long lastSyncTime;
    @Column
    private String lastError;
    @Column
    private Integer createdUid;
    @Column
    private Long createdTime;
    @Column
    private Integer updatedUid;
    @Column
    private Long updatedTime;
    @Transient
    private String clusterName;
    @Transient
    private String health;
    @Transient
    private String healthText;

}
