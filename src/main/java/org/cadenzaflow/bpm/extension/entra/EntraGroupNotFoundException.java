package org.cadenzaflow.bpm.extension.entra;

/**
 * Thrown in case a group cannot be found in the Entra ID tenant.
 */
public class EntraGroupNotFoundException extends Exception {

  private static final long serialVersionUID = 1L;

  public EntraGroupNotFoundException(String message) {
    super(message);
  }

  public EntraGroupNotFoundException(String message, Throwable cause) {
    super(message, cause);
  }
}
