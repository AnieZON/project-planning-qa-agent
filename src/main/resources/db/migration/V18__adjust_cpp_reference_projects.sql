UPDATE job_agent_project
SET status = 'REFERENCE',
    tech_stack_json = '["C","网络编程","事件循环","缓存","内存管理","高性能服务器"]',
    project_summary = 'Redis 是高性能内存数据库，主要实现语言是 C。它可作为 C/C++ 服务端事件循环、网络模型和内存管理的参考项目，但不作为 C++ 软件开发首推项目。',
    readme_summary = 'Redis 是高性能内存数据库，主要实现语言是 C。它可作为 C/C++ 服务端事件循环、网络模型和内存管理的参考项目，但不作为 C++ 软件开发首推项目。',
    updated_at = NOW()
WHERE tenant_id = 'public'
  AND project_url = 'https://github.com/redis/redis';
