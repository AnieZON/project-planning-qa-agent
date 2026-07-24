package com.enterprise.iqk.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.enterprise.iqk.domain.JobAgentProject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface JobAgentProjectMapper extends BaseMapper<JobAgentProject> {

    @Select("""
            SELECT * FROM job_agent_project
            WHERE tenant_id = #{tenantId}
              AND project_url = #{projectUrl}
            LIMIT 1
            """)
    JobAgentProject findByTenantAndUrl(@Param("tenantId") String tenantId,
                                       @Param("projectUrl") String projectUrl);

    @Select("""
            SELECT * FROM job_agent_project
            WHERE tenant_id = #{tenantId}
              AND id = #{id}
            LIMIT 1
            """)
    JobAgentProject findByTenantAndId(@Param("tenantId") String tenantId,
                                      @Param("id") Long id);

    @Select("""
            SELECT * FROM job_agent_project
            WHERE tenant_id = #{tenantId}
            ORDER BY updated_at DESC
            LIMIT #{limit}
            """)
    List<JobAgentProject> findLatestByTenant(@Param("tenantId") String tenantId,
                                             @Param("limit") int limit);
}
