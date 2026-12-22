-- =====================================================================
-- V42 · Aviso de uso de la ubicación, versión 0.2 (D269, regla 6).
--
-- La app pasa a ofrecer el permiso OPCIONAL «Permitir todo el tiempo»: con él, si el celular cierra
-- la app en pleno turno, el envío de la ubicación vuelve solo. Fuera del turno no se registra nada,
-- con o sin ese permiso. El aviso que acepta el agente tiene que decirlo, así que se agrega una
-- versión nueva del texto. Respecto de la 0.1 solo cambia eso: finalidad, plazo de 90 días, quién
-- ve los datos y derechos quedan igual.
--
-- SIGUE SIENDO UN BORRADOR PARA REVISIÓN LEGAL (Ley 29733): lo valida un abogado.
--
-- Qué pasa al instalarla: la versión vigente es la de «vigente_desde» más reciente (AppRepositorio
-- .avisoVigente), así que desde este momento la 0.2 es la vigente y cada agente tiene que leerla y
-- aceptarla en la app, con el mecanismo de siempre (la app le muestra «Uso de tu ubicación»).
-- Mientras no la acepte, el servidor no recibe su ubicación (AVISO_PENDIENTE).
--
-- No se toca nada de lo ya guardado (regla 4): la versión 0.1 y las respuestas que dieron los
-- agentes a la 0.1 quedan como están. La aplicación sigue sin poder cambiar estos textos (V39).
-- =====================================================================

INSERT INTO texto_consentimiento (version, texto, borrador_legal, vigente_desde) VALUES
 ('0.2',
  'BORRADOR PARA REVISIÓN LEGAL. SISOL registrará la ubicación de su celular únicamente durante su turno '
  || 'asignado, con la finalidad de verificar su presencia en el puesto y su seguridad. Durante el turno la '
  || 'ubicación se registra aunque la aplicación no esté en pantalla o el celular esté bloqueado. Si usted da a '
  || 'la aplicación el permiso de ubicación «Permitir todo el tiempo», se registra también cuando el celular '
  || 'haya cerrado la aplicación en pleno turno: el envío vuelve solo, sin que usted la abra. Ese permiso es '
  || 'opcional: si no lo da, la aplicación funciona igual y le avisa para que la abra (en los celulares con '
  || 'Android 8 o 9 no existe aparte: va incluido en el permiso de ubicación). Fuera de su turno no se registra '
  || 'ninguna ubicación, con o sin ese permiso. Los datos se guardan 90 días y solo los ve personal autorizado. '
  || 'Puede ejercer sus derechos de acceso, rectificación, cancelación y oposición (Ley 29733) ante '
  || '[ÁREA RESPONSABLE – COMPLETAR]. [TEXTO A VALIDAR POR ABOGADO].',
  true,
  now());
