DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='hw_runtime') THEN
    REVOKE CREATE ON SCHEMA public FROM PUBLIC;
    GRANT USAGE ON SCHEMA public TO hw_runtime;
    REVOKE ALL ON TABLE schema_migrations FROM hw_runtime;
    GRANT SELECT,INSERT,DELETE ON users TO hw_runtime;
    GRANT SELECT,INSERT,UPDATE,DELETE ON pairing_requests,devices,device_links,screen_sessions TO hw_runtime;
    GRANT SELECT,INSERT,DELETE ON location_history,signaling TO hw_runtime;
    GRANT SELECT ON locations TO hw_runtime;
    GRANT INSERT,DELETE ON audit_logs TO hw_runtime;
    GRANT SELECT(created_at) ON audit_logs TO hw_runtime;
    GRANT USAGE ON SEQUENCE audit_logs_id_seq,signaling_seq_seq TO hw_runtime;
  END IF;
END $$;
