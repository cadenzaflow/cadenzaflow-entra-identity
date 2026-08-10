package org.cadenzaflow.bpm.extension.entra;

/**
 * Thrown in case a user cannot be found in the Entra ID tenant.
 */
public class EntraUserNotFoundException extends Exception {

  private static final long serialVersionUID = 1L;

  public EntraUserNotFoundException(String message) {
    super(message);
  }

  public EntraUserNotFoundException(String message, Throwable cause) {
    super(message, cause);
  }
}
