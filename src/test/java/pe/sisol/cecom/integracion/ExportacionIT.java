package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.exportar.ServicioExportacion;

/** D220: «Descargar todo el sistema». */
@SpringBootTest
@ActiveProfiles("test")
class ExportacionIT extends ConBaseDeDatos {

  @Autowired JdbcClient jdbc;
  @Autowired ServicioExportacion exportacion;

  @Test
  @DisplayName(
      "El ZIP trae un archivo por tabla, el tareo y el LEEME, sin claves; solo el administrador")
  void todoElSistema() throws Exception {
    long id =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ADMIN_INICIAL)
            .query(Long.class)
            .single();
    UsuarioActual admin =
        new UsuarioActual(
            id,
            ADMIN_INICIAL,
            "Admin",
            "ADMIN",
            null,
            null,
            false,
            Set.of("EXPORTAR", "CONFIG_EDITAR", "TAREO_VER", "TAREO_CORREGIR"));
    UsuarioActual operador =
        new UsuarioActual(id, "op", "Op", "OPERADOR", null, null, false, Set.of("EXPORTAR"));
    assertThatThrownBy(() -> exportacion.escribir(operador, new ByteArrayOutputStream()))
        .isInstanceOf(ErrorDeNegocio.class);

    // Hallazgo 149: con un día programado de antes de 2024 (el primer mes del tareo) la descarga
    // completa fallaba y no se podía bajar nada. Se programa uno de 2019 para comprobarlo.
    long antiguo =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES ('48980001',"
                    + " 'De Prueba', 'Exportación Antigua', 1, 'DESCANSERO') RETURNING id")
            .query(Long.class)
            .single();
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, DATE '2019-06-10', 'DIURNO',
                   (DATE '2019-06-10' + time '07:00') AT TIME ZONE 'America/Lima',
                   (DATE '2019-06-10' + time '19:00') AT TIME ZONE 'America/Lima', :u
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", antiguo)
        .param("u", id)
        .update();

    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try {
      exportacion.escribir(admin, b);
    } finally {
      // El agente de prueba queda de baja para no entrar en la programación de otras pruebas.
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                  + " 'Fin de la prueba automática' WHERE id = :a AND activo")
          .param("u", id)
          .param("a", antiguo)
          .update();
    }
    Map<String, byte[]> archivos = new HashMap<>();
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b.toByteArray()))) {
      for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
        archivos.put(e.getName(), z.readAllBytes());
      }
    }
    assertThat(archivos).containsKeys("LEEME.txt", "tablas/usuario.xlsx", "tablas/bitacora.xlsx");
    assertThat(archivos.keySet()).noneMatch(n -> n.contains("spring_session"));
    // El tareo sale desde su primer mes (enero de 2024) hasta hoy, y nada anterior.
    assertThat(archivos.keySet()).anyMatch(n -> n.startsWith("tareo/") && n.contains("2024-01"));
    assertThat(archivos.keySet())
        .noneMatch(n -> n.startsWith("tareo/") && (n.contains("2019") || n.contains("2023")));
    assertThat(new String(archivos.get("LEEME.txt"), StandardCharsets.UTF_8))
        .contains("DATOS PERSONALES");
    // Ninguna clave: los .xlsx son ZIP por dentro; se revisa el texto de sus hojas.
    for (Map.Entry<String, byte[]> e : archivos.entrySet()) {
      if (!e.getKey().endsWith(".xlsx")) {
        continue;
      }
      try (ZipInputStream x = new ZipInputStream(new ByteArrayInputStream(e.getValue()))) {
        for (ZipEntry h = x.getNextEntry(); h != null; h = x.getNextEntry()) {
          String t = new String(x.readAllBytes(), StandardCharsets.UTF_8);
          assertThat(t).as(e.getKey()).doesNotContain("$argon2id$").doesNotContain("hash_clave");
        }
      }
    }
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'EXPORTACION_COMPLETA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);
  }
}
