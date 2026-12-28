# AutoCapture

Aplicación Android independiente. Base inicial para Android 11 (minSdk/targetSdk 30, compileSdk 34).

## Flujo
1. El usuario concede permiso de captura de pantalla.
2. Captura la pantalla, recorta márgenes exteriores negros y guarda en `Pictures/AutoCapture`.
3. Oculta el botón flotante mientras captura.
4. Ejecuta un toque de Accesibilidad al 75% del ancho y 50% del alto (centro-derecha).
5. Espera el intervalo configurado y repite. Se detiene desde el botón flotante o la notificación.

## Permisos
- MediaProjection: consentimiento del sistema al iniciar.
- Mostrar sobre otras aplicaciones: botón flotante DETENER.
- Accesibilidad: necesario para tocar fuera de AutoCapture; se activa manualmente.

## Limitación conocida
La detección inicial recorta bandas oscuras uniformes desde los cuatro bordes. No detecta contornos interiores ni garantiza separar barras de interfaz de contenido cuando no existe un borde oscuro claro. Validar con capturas reales antes de usar en ciclos prolongados.
