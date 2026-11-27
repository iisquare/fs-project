package com.iisquare.fs.web.bi.dao;

import com.iisquare.fs.base.jpa.mvc.DaoBase;
import com.iisquare.fs.web.bi.entity.Deployment;

import java.util.List;
import java.util.Optional;

public interface DeploymentDao extends DaoBase<Deployment, Integer> {

    Optional<Deployment> findFirstByDiagramIdAndClusterId(Integer diagramId, Integer clusterId);

    List<Deployment> findAllByOrderByUpdatedTimeDesc();

    List<Deployment> findAllByDesiredState(String desiredState);

    long countByDesiredState(String desiredState);

    List<Deployment> findAllByActiveJobIdInOrLastJobIdIn(
            List<Integer> activeJobIds, List<Integer> lastJobIds);

}
