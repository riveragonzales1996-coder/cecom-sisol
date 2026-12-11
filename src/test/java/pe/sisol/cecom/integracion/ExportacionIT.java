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

    ByteArrayOutputStream b = new ByteArrayOutputStream();
    exportacion.escribir(admin, b);
    Map<String, byte[]> archivos = new HashMap<>();
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b.toByteArray()))) {
      for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
        archivos.put(e.getName(), z.readAllBytes());
      }
    }
    assertThat(archivos).containsKeys("LEEME.txt", "tablas/usuario.xlsx", "tablas/bitacora.xlsx");
    assertThat(archivos.keySet()).noneMatch(n -> n.contains("spring_session"));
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
