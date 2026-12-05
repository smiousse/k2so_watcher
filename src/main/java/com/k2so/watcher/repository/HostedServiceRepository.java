package com.k2so.watcher.repository;

import com.k2so.watcher.model.HostedService;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface HostedServiceRepository extends JpaRepository<HostedService, Long> {

    List<HostedService> findByEnabledTrue();

    boolean existsByIconKey(String iconKey);
}
