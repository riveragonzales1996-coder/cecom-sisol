package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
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
import pe.sisol.cecom.programacion.ExcelProgramacion;

/** D242: Excel de la programación de un mes, desde Configuración. */
@SpringBootTest
@ActiveProfiles("test")
class ProgramacionExcelIT extends ConBaseDeDatos {

  @Autowired JdbcClient jdbc;
  @Autowired ExcelProgramacion excel;

  private long agente(String dni, String apellidos, long admin) {
    long a =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES (:d, 'Prueba',"
                    + " :a, 1, 'DESCANSERO') RETURNING id")
            .param("d", dni)
            .param("a", apellidos)
            .query(Long.class)
            .single();
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, DATE '2025-06-10', 'DIURNO',
                   (DATE '2025-06-10' + time '07:00') AT TIME ZONE 'America/Lima',
                   (DATE '2025-06-10' + time '19:00') AT TIME ZONE 'America/Lima', :u
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", a)
        .param("u", admin)
        .update();
    return a;
  }

  private void deBaja(long agente, long admin) {
    jdbc.sql(
            "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                + " 'Fin de la prueba automática' WHERE id = :a AND activo")
        .param("u", admin)
        .param("a", agente)
        .update();
  }

  @Test
  @DisplayName(
      "Una fila por agente con su turno y sede por día, días libres y agentes de baja; solo el"
          + " administrador; queda en la bitácora")
  void programacionDelMes() throws Exception {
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
            Set.of("ASIGNACIONES_EDITAR", "EXPORTAR"));
    UsuarioActual operador =
        new UsuarioActual(id, "op", "Op", "OPERADOR", null, null, false, Set.of("EXPORTAR"));
    UsuarioActual supervisor =
        new UsuarioActual(
            id, "sup", "Sup", "SUPERVISOR", null, null, false, Set.of("PROGRAMACION_VER"));
    assertThatThrownBy(() -> excel.excel(operador, "2025-06")).isInstanceOf(ErrorDeNegocio.class);
    assertThatThrownBy(() -> excel.excel(supervisor, "2025-06")).isInstanceOf(ErrorDeNegocio.class);
    assertThatThrownBy(() -> excel.excel(admin, "2023-12")).isInstanceOf(ErrorDeNegocio.class);
    assertThatThrownBy(() -> excel.excel(admin, "junio")).isInstanceOf(ErrorDeNegocio.class);

    long vigente = agente("48970001", "Excel Vigente", id);
    long baja = agente("48970002", "Excel Retirado", id);
    jdbc.sql(
            "INSERT INTO dia_libre (agente_id, fecha, tipo, creado_por) VALUES (:a, DATE"
                + " '2025-06-11', 'VACACIONES', :u)")
        .param("a", vigente)
        .param("u", id)
        .update();
    ExcelProgramacion.Archivo a;
    try {
      deBaja(baja, id);
      a = excel.excel(admin, "2025-06");
    } finally {
      // Los agentes de prueba quedan de baja para no entrar en la programación de otras pruebas.
      deBaja(vigente, id);
      deBaja(baja, id);
    }

    assertThat(a.nombre()).isEqualTo("programacion-2025-06.xlsx");
    Map<String, String> partes = new HashMap<>();
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(a.contenido()))) {
      for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
        partes.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    assertThat(partes.get("xl/workbook.xml"))
        .contains("Por sede", "Supervisores", "Detalle", "Leyenda");
    String hoja = partes.get("xl/worksheets/sheet1.xml");
    // Junio de 2025 tiene 30 días: el 1 es domingo y el 30, lunes.
    assertThat(hoja).contains("D 1", "L 30").doesNotContain("M 31");
    assertThat(hoja).contains("Excel Vigente, Prueba", "Excel Retirado, Prueba");
    assertThat(hoja).contains("Descansero (de baja)");
    assertThat(hoja).contains("D · S.");
    assertThat(hoja).contains(">V<");
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'PROGRAMACION_EXPORTADA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);
  }
}
