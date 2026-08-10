package org.cadenzaflow.bpm.extension.entra;

import java.util.List;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.GroupQuery;
import org.cadenzaflow.bpm.engine.impl.GroupQueryImpl;
import org.cadenzaflow.bpm.engine.impl.Page;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandContext;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Entra ID specific group query implementation.
 */
public class EntraGroupQuery extends GroupQueryImpl {

  private static final long serialVersionUID = 1L;

  public EntraGroupQuery() {
    super();
  }

  public EntraGroupQuery(CommandExecutor commandExecutor) {
    super(commandExecutor);
  }

  // execute queries ////////////////////////////

  @Override
  public long executeCount(CommandContext commandContext) {
    return getEntraIdentityProvider(commandContext).findGroupCountByQueryCriteria(this);
  }

  @Override
  public List<Group> executeList(CommandContext commandContext, Page page) {
    return getEntraIdentityProvider(commandContext).findGroupByQueryCriteria(this);
  }

  protected EntraIdentityProviderSession getEntraIdentityProvider(CommandContext commandContext) {
    return (EntraIdentityProviderSession) commandContext.getReadOnlyIdentityProvider();
  }

  // unimplemented features //////////////////////////////////

  @Override
  public GroupQuery memberOfTenant(String tenantId) {
    throw new UnsupportedOperationException(
        "The Entra ID identity provider does currently not support tenant queries.");
  }
}
