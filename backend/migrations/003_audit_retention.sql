-- Only the schema owner can delete arbitrary audit rows. The runtime can
-- request the fixed retention policy, with no parameters or dynamic SQL.
CREATE FUNCTION public.prune_expired_audit() RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog
AS $$
  DELETE FROM public.audit_logs WHERE created_at <= now() - interval '30 days';
$$;
REVOKE ALL ON FUNCTION public.prune_expired_audit() FROM PUBLIC;
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'hw_runtime') THEN
    REVOKE DELETE, SELECT(created_at) ON public.audit_logs FROM hw_runtime;
    GRANT EXECUTE ON FUNCTION public.prune_expired_audit() TO hw_runtime;
  END IF;
END $$;
