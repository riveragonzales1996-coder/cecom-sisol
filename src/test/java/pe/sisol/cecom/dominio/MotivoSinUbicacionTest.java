package pe.sisol.cecom.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.dominio.MotivoSinUbicacion.SuApp;

/** Hallazgo 300: por qué un agente con turno todavía no mandó su ubicación. */
class MotivoSinUbicacionTest {

  /** 22/12/2026 a las 10:00 en Lima; sus ubicaciones de este turno cuentan desde las 06:00. */
  private static final Instant AHORA = Instant.parse("2026-12-22T15:00:00Z");

  private static final Instant TURNO_DESDE = Instant.parse("2026-12-22T11:00:00Z");
  private static final Instant AYER = Instant.parse("2026-12-21T20:00:00Z");
  private static final Instant HACE_4_MIN = AHORA.minusSeconds(240);

  private static MotivoSinUbicacion sinCelular(Instant codigoVence, Instant revocadoEn) {
    return MotivoSinUbicacion.de(
        new SuApp(false, codigoVence, revocadoEn, null, null, null, null, null, TURNO_DESDE),
        AHORA);
  }

  private static SuApp activa(
      Boolean aviso, Boolean gps, String permiso, Instant estadoEn, Instant contacto) {
    return new SuApp(true, null, null, aviso, gps, permiso, estadoEn, contacto, TURNO_DESDE);
  }

  private static MotivoSinUbicacion motivo(SuApp s) {
    return MotivoSinUbicacion.de(s, AHORA);
  }

  @Test
  @DisplayName("El orden de la lista: del motivo que hay que resolver primero al último")
  void elOrdenEsElDeResolver() {
    assertEquals(
        List.of(
            "SIN_APP",
            "CODIGO_PENDIENTE",
            "CODIGO_VENCIDO",
            "AVISO_SIN_RESPUESTA",
            "AVISO_NO_ACEPTADO",
            "AVISO_POR_REVISAR",
            "SIN_PERMISO_PRECISO",
            "GPS_APAGADO",
            "APP_SIN_ABRIR",
            "ENVIO_SIN_EMPEZAR",
            "CONECTADA_SIN_UBICACION"),
        Stream.of(MotivoSinUbicacion.values()).map(Enum::name).toList());
  }

  @Test
  @DisplayName("Sin celular registrado: sin app, con un código por usar o con el código vencido")
  void sinCelularRegistrado() {
    assertEquals(MotivoSinUbicacion.SIN_APP, sinCelular(null, null));
    assertEquals(MotivoSinUbicacion.CODIGO_PENDIENTE, sinCelular(AHORA.plusSeconds(1), null));
    assertEquals(MotivoSinUbicacion.CODIGO_PENDIENTE, sinCelular(AHORA.plusSeconds(1), AYER));
    // A su hora exacta ya venció, igual que en Personal (hallazgo 296).
    assertEquals(MotivoSinUbicacion.CODIGO_VENCIDO, sinCelular(AHORA, null));
    assertEquals(MotivoSinUbicacion.CODIGO_VENCIDO, sinCelular(HACE_4_MIN, AYER));
    // Después de vencer el código, le bloquearon el celular: necesita uno nuevo, desde cero.
    assertEquals(MotivoSinUbicacion.SIN_APP, sinCelular(AYER, HACE_4_MIN));
    assertEquals(MotivoSinUbicacion.SIN_APP, sinCelular(null, AYER));
  }

  @Test
  @DisplayName("Con la app activada: primero el aviso, después el permiso y después el GPS")
  void conLaAppActivada() {
    assertEquals(
        MotivoSinUbicacion.AVISO_SIN_RESPUESTA,
        motivo(activa(null, false, "NINGUNO", HACE_4_MIN, HACE_4_MIN)));
    assertEquals(
        MotivoSinUbicacion.AVISO_NO_ACEPTADO,
        motivo(activa(false, false, "NINGUNO", HACE_4_MIN, HACE_4_MIN)));
    for (String permiso : List.of("APROXIMADA", "NINGUNO")) {
      assertEquals(
          MotivoSinUbicacion.SIN_PERMISO_PRECISO,
          motivo(activa(true, false, permiso, HACE_4_MIN, HACE_4_MIN)));
    }
    assertEquals(
        MotivoSinUbicacion.GPS_APAGADO,
        motivo(activa(true, false, "PRECISA", HACE_4_MIN, HACE_4_MIN)));
    // Un código pendiente para OTRO celular no quita que la app ya esté activada.
    assertEquals(
        MotivoSinUbicacion.GPS_APAGADO,
        motivo(
            new SuApp(
                true,
                AHORA.plusSeconds(60),
                null,
                true,
                false,
                "PRECISA",
                HACE_4_MIN,
                HACE_4_MIN,
                TURNO_DESDE)));
  }

  @Test
  @DisplayName(
      "Lo que el celular informó en un turno anterior no se da por cierto ahora: se dice que no"
          + " abrió la app o que no se sabe")
  void loDeUnTurnoAnteriorNoVale() {
    // Ayer tenía el GPS apagado y sin permiso, y hoy no se conectó: eso es lo que se sabe.
    assertEquals(
        MotivoSinUbicacion.APP_SIN_ABRIR, motivo(activa(true, false, "NINGUNO", AYER, AYER)));
    assertEquals(MotivoSinUbicacion.APP_SIN_ABRIR, motivo(activa(true, null, null, null, AYER)));
    // Hoy el celular se conectó (lo hace solo cada hora, con la app cerrada), pero no informó cómo
    // están: el envío del turno no empezó. No es una falla del GPS.
    SuApp conectada = activa(true, false, "NINGUNO", AYER, HACE_4_MIN);
    assertEquals(MotivoSinUbicacion.ENVIO_SIN_EMPEZAR, motivo(conectada));
    assertFalse(conectada.informoEnEsteTurno());
    // Informó en este turno que está todo bien y aun así no manda nada.
    SuApp todoBien = activa(true, true, "PRECISA", HACE_4_MIN, HACE_4_MIN);
    assertEquals(MotivoSinUbicacion.CONECTADA_SIN_UBICACION, motivo(todoBien));
    assertTrue(todoBien.informoEnEsteTurno());
    // Desde la hora exacta en que cuentan sus ubicaciones ya es de este turno.
    assertEquals(
        MotivoSinUbicacion.CONECTADA_SIN_UBICACION,
        motivo(activa(true, true, "PRECISA", TURNO_DESDE, TURNO_DESDE)));
    assertEquals(
        MotivoSinUbicacion.APP_SIN_ABRIR,
        motivo(activa(true, null, null, null, TURNO_DESDE.minusSeconds(1))));
  }

  @Test
  @DisplayName("Quien no gestiona al personal no ve si un agente no aceptó el aviso o no respondió")
  void laRespuestaAlAvisoEsReservada() {
    for (MotivoSinUbicacion m : MotivoSinUbicacion.values()) {
      boolean delAviso =
          m == MotivoSinUbicacion.AVISO_SIN_RESPUESTA || m == MotivoSinUbicacion.AVISO_NO_ACEPTADO;
      assertEquals(m, m.para(true));
      assertEquals(delAviso ? MotivoSinUbicacion.AVISO_POR_REVISAR : m, m.para(false));
    }
  }
}
