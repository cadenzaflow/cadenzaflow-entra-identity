package org.cadenzaflow.bpm.extension.entra;

import java.util.List;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.identity.UserQuery;
import org.cadenzaflow.bpm.engine.impl.Page;
import org.cadenzaflow.bpm.engine.impl.UserQueryImpl;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandContext;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Entra ID specific user query implementation.
 */
public class EntraUserQuery extends UserQueryImpl {

  private static final long serialVersionUID = 1L;

  public EntraUserQuery() {
    super();
  }

  public EntraUserQuery(CommandExecutor commandExecutor) {
    super(commandExecutor);
  }

  // execute queries /////////////////////////////////////////

  @Override
  public long executeCount(CommandContext commandContext) {
    return getEntraIdentityProvider(commandContext).findUserCountByQueryCriteria(this);
  }

  @Override
  public List<User> executeList(CommandContext commandContext, Page page) {
    return getEntraIdentityProvider(commandContext).findUserByQueryCriteria(this);
  }

  protected EntraIdentityProviderSession getEntraIdentityProvider(CommandContext commandContext) {
    return (EntraIdentityProviderSession) commandContext.getReadOnlyIdentityProvider();
  }

  // unimplemented features //////////////////////////////////

  @Override
  public UserQuery memberOfTenant(String tenantId) {
    throw new UnsupportedOperationException(
        "The Entra ID identity provider does currently not support tenant queries.");
  }

  @Override
  public UserQuery potentialStarter(String procDefId) {
    throw new UnsupportedOperationException(
        "The Entra ID identity provider does currently not support potential starter queries.");
  }
}
