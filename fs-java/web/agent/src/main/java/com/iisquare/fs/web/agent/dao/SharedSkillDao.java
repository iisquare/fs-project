package com.iisquare.fs.web.agent.dao;

import com.iisquare.fs.base.jpa.mvc.DaoBase;
import com.iisquare.fs.web.agent.entity.SharedSkill;

import java.util.Optional;

public interface SharedSkillDao extends DaoBase<SharedSkill, Integer> {

    Optional<SharedSkill> findBySkillId(Integer skillId);

    long deleteBySkillId(Integer skillId);

}
