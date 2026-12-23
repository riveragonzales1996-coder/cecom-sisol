#!/bin/sh
# Candado local (D274): impide que Claude suba a main, fuerce una subida, borre ramas o tags de
# GitHub o una un pull request. Lo llama .claude/settings.json antes de cada comando.
# Solo usa sh y awk: funciona igual en Linux y en Windows (Git Bash).
# Salida 0 = se permite. Salida 2 = se bloquea, y el motivo va por la salida de errores.
# Es una ayuda contra descuidos, no una muralla: el candado de verdad son las reglas de GitHub.

LC_ALL=C awk '
function bloquear(motivo) {
  print "CANDADO (D274): " motivo " Lo hace el usuario, no Claude. No busques otra forma de hacerlo." > "/dev/stderr"
  bloqueado = 1
  exit 2
}
# Saca el texto de "command" del JSON y deshace sus escapes.
function comando(json,   i, c, s) {
  if (!match(json, /"command"[ \t\r\n]*:[ \t\r\n]*"/)) return ""
  for (i = RSTART + RLENGTH; i <= length(json); i++) {
    c = substr(json, i, 1)
    if (c == "\"") break
    if (c == "\\") {
      i++; c = substr(json, i, 1)
      if (c == "n" || c == "r") c = "\n"
      else if (c == "t") c = " "
      else if (c == "u") {
        c = tolower(substr(json, i + 1, 4)); i += 4
        c = (c == "0026") ? "&" : (c == "0027") ? "\047" : (c == "003b") ? ";" : (c == "007c") ? "|" : "?"
      }
    }
    s = s c
  }
  return s
}
# Parte el texto en palabras (respeta las comillas) y revisa cada orden por separado.
function revisar(texto, nivel,   i, c, sig, comilla, hay, pal, n, p, k) {
  if (nivel > 4) return
  n = 0; pal = ""; hay = 0; comilla = ""
  texto = texto "\n"
  for (i = 1; i <= length(texto); i++) {
    c = substr(texto, i, 1); sig = substr(texto, i + 1, 1)
    if (comilla != "") {
      if (c == comilla) comilla = ""
      else if (c == "\\" && comilla == "\"" && sig == "\"") { pal = pal sig; i++ }
      else pal = pal c
      continue
    }
    if (c == "\"" || c == "\047") { comilla = c; hay = 1; continue }
    if ((c == "\\" || c == "`") && sig == "\n") { i++; continue }
    if (c ~ /[ \t\n;&|(){}]/) {
      if (hay) { p[++n] = pal; pal = ""; hay = 0 }
      if (c != " " && c != "\t" && n) { orden(p, n, nivel); n = 0 }
      continue
    }
    pal = pal c; hay = 1
  }
  if (hay) p[++n] = pal
  if (n) orden(p, n, nivel)
}
function orden(p, n, nivel,   i, j, nombre, todo) {
  todo = ""
  for (i = 1; i <= n; i++) todo = todo " " p[i]
  for (i = 1; i <= n; i++) {
    # Un comando dentro de otro: bash -c "...", powershell -Command "...", eval "..."
    if (i > 1 && p[i] ~ /[ \t\n]/ && tolower(p[i-1]) ~ /^(-[a-z]*c|-command|eval|iex|invoke-expression)$/) revisar(p[i], nivel + 1)
    nombre = tolower(p[i]); sub(/^.*[\/\\]/, "", nombre); sub(/\.exe$/, "", nombre); sub(/^\$/, "", nombre)
    if (nombre == "git") {
      j = i + 1
      while (j <= n && p[j] ~ /^-/) j += (p[j] ~ /^(-C|-c|--git-dir|--work-tree|--namespace|--exec-path|--config-env)$/) ? 2 : 1
      if (p[j] == "push" && j <= n) subida(p, j + 1, n)
      if (p[j] == "send-pack" && j <= n) bloquear("subir con git send-pack no está permitido.")
    }
    if (nombre == "gh") github(p, i + 1, n, todo)
  }
}
function subida(p, i, n,   a, destino, sueltas, ramas, tags, remoto) {
  sueltas = 0; ramas = 0; tags = 0; remoto = 0
  for (; i <= n; i++) {
    a = p[i]
    if (a ~ /^[0-9]*[<>]/) { if (a ~ /[<>]$/) i++; continue }
    if (a ~ /^(-o|--push-option|--receive-pack|--exec)$/) { i++; continue }
    if (a == "--repo") { i++; remoto = 1; continue }
    if (a ~ /^--repo=/) { remoto = 1; continue }
    if (a ~ /^--forc/ || a ~ /^-[a-zA-Z]*f[a-zA-Z]*$/) bloquear("la subida forzada (force push) está prohibida.")
    if (a ~ /^--(de|mi|pru)/ || a ~ /^-[a-zA-Z]*d[a-zA-Z]*$/) bloquear("no se borran ramas ni tags de GitHub.")
    if (a ~ /^--(al|br)/) bloquear("subir todas las ramas a la vez incluye main.")
    if (a == "--tags") { tags = 1; continue }
    if (a ~ /^-/) continue
    sueltas++
    if (sueltas == 1 && !remoto) continue
    if (a == "tag") { i++; ramas++; continue }
    ramas++
    if (a ~ /^\+/) bloquear("la subida forzada (+rama) está prohibida.")
    if (a ~ /^:/) bloquear("no se borran ramas ni tags de GitHub.")
    destino = a; sub(/^.*:/, "", destino)
    if (destino ~ /[$`*%]/ || destino == "" || destino == "HEAD" || destino == "@") bloquear("escribe el nombre exacto de la rama: git push origin <rama>.")
    if (tolower(destino) ~ /^(refs\/)?(heads\/)?main$/) bloquear("nadie sube directo a main: se entra por pull request.")
  }
  if (!ramas && !tags) bloquear("escribe el nombre exacto de la rama: git push origin <rama>.")
}
function github(p, i, n, todo,   k, escribe) {
  if (p[i] == "pr" && p[i+1] == "merge" && i < n) bloquear("el pull request lo une el usuario.")
  if (p[i] == "pr" && p[i+1] == "close" && todo ~ / (-d|--delete-branch)/) bloquear("no se borran ramas de GitHub.")
  if (p[i] == "release" && p[i+1] == "delete" && todo ~ / --cleanup-tag/) bloquear("no se borran tags de GitHub.")
  if (p[i] != "api") return
  if (todo ~ /(mergePullRequest|enablePullRequestAutoMerge|mergeBranch|deleteRef|updateRef|RepositoryRuleset *\()/) bloquear("esa orden de la API cambia main, ramas o el candado.")
  escribe = (toupper(todo) ~ / (-X|--METHOD)[ =]?(POST|PUT|PATCH|DELETE)/)
  for (k = i; k <= n; k++) if (p[k] ~ /^(-f|-F|--field|--raw-field|--input)/) escribe = escribe || (toupper(todo) !~ / (-X|--METHOD)[ =]?GET/)
  if (escribe && todo ~ /(\/rulesets|\/git\/refs|\/pulls\/[0-9]+\/merge|\/merges|\/branches\/|\/contents\/)/) bloquear("esa orden de la API cambia main, ramas o el candado.")
}
{ json = json $0 "\n" }
END { if (!bloqueado) { revisar(comando(json), 0); exit 0 } }
'
