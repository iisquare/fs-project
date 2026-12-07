package com.iisquare.fs.web.agent.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.DynamicInsert;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 共享技能空间中的安装记录。
 *
 * 记录技能安装到共享空间时固定的版本。新版本不会在 runtime 中自动生效，
 * 必须重新安装后才更新安装记录并挂载。技能授权角色仍由 {@link Skill#getRoleIds()} 维护。
 */
@Entity
@Table(name = "skill_shared", uniqueConstraints = {
        @UniqueConstraint(name = "uk_skill_shared_skill", columnNames = "skill_id")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@DynamicInsert
@DynamicUpdate
public class SharedSkill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    @Column
    private Integer skillId;
    @Column
    private Integer versionId;
    @Column
    private Long installedTime;
    @Column
    private Integer installedUid;
    @Column
    private Long updatedTime;
    @Column
    private Integer updatedUid;

}
