package pe.sisol.cecom.app;

import java.security.Principal;

/**
 * El agente que usa la app, identificado por el secreto de SU celular registrado. Se vuelve a
 * comprobar en cada petición: si el administrador bloquea la app o da de baja al agente, surte
 * efecto al instante.
 */
public record AgenteActual(long agenteId, long celularId, String nombres, String apellidos)
    implements Principal {

  @Override
  public String getName() {
    return "agente:" + agenteId;
  }

  /** Como se escribe en la bitácora y en la consola: «Apellidos, Nombres». */
  public String nombre() {
    return apellidos + ", " + nombres;
  }
}
