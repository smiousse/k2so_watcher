package com.k2so.watcher.repository;

import com.k2so.watcher.model.ServiceHost;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ServiceHostRepository extends JpaRepository<ServiceHost, Long> {

    @Query("SELECT DISTINCT h FROM ServiceHost h LEFT JOIN FETCH h.services ORDER BY h.sortOrder, h.id")
    List<ServiceHost> findAllWithServices();
}
