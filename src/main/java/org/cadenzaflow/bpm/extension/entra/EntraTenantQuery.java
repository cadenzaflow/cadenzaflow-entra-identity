package org.cadenzaflow.bpm.extension.entra;

import java.util.Collections;
import java.util.List;
import org.cadenzaflow.bpm.engine.identity.Tenant;
import org.cadenzaflow.bpm.engine.impl.Page;
import org.cadenzaflow.bpm.engine.impl.TenantQueryImpl;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandContext;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Multi-tenancy is not supported by the Entra ID plugin; the query always returns
 * <code>0</code> or an empty list.
 */
public class EntraTenantQuery extends TenantQueryImpl {

  private static final long serialVersionUID = 1L;

  public EntraTenantQuery() {
    super();
  }

  public EntraTenantQuery(CommandExecutor commandExecutor) {
    super(commandExecutor);
  }

  @Override
  public long executeCount(CommandContext commandContext) {
    return 0;
  }

  @Override
  public List<Tenant> executeList(CommandContext commandContext, Page page) {
    return Collections.emptyList();
  }
}
