package org.cadenzaflow.bpm.extension.entra.plugin;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cadenzaflow.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.Test;

class EntraIdentityProviderPluginTests {

  @Test
  void failsFastOnMissingMandatoryParameters() {
    EntraIdentityProviderPlugin plugin = new EntraIdentityProviderPlugin();

    IllegalStateException ex = assertThrows(IllegalStateException.class,
        () -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()));

    assertTrue(ex.getMessage().contains("tenantId"));
    assertTrue(ex.getMessage().contains("clientId"));
    assertTrue(ex.getMessage().contains("clientSecret"));
  }

  @Test
  void failsFastOnConflictingUserIdMappingFlags() {
    EntraIdentityProviderPlugin plugin = new EntraIdentityProviderPlugin();
    plugin.setTenantId("t");
    plugin.setClientId("c");
    plugin.setClientSecret("s");
    plugin.setUseEmailAsCamundaUserId(true);
    plugin.setUseUpnAsCamundaUserId(true);

    IllegalStateException ex = assertThrows(IllegalStateException.class,
        () -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()));

    assertTrue(ex.getMessage().contains("useEmailAsCamundaUserId"));
  }
}
