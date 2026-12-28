# AutoCapture

Aplicación Android independiente, compatible desde Android 11 (API 30).

## Permisos y puesta en marcha
1. Permitir que AutoCapture se muestre sobre otras aplicaciones (botón flotante).
2. Activar AutoCapture en Ajustes > Accesibilidad para permitir pulsaciones fuera de la app.
3. Pulsar INICIAR y aceptar el diálogo de captura de pantalla de Android.
4. El control flotante INICIAR/DETENER permanece disponible mientras el servicio está activo. La notificación también permite detener la captura.

Android exige autorización explícita de MediaProjection en cada nueva sesión; la aplicación no puede concederla silenciosamente.

## Configurar la zona de pulsación
- Elegir CONFIGURAR ZONA DE PULSACIÓN y tocar la posición deseada en la pantalla.
- La coordenada se guarda como porcentaje del ancho y alto y persiste al cerrar la app.
- Antes de cada pulsación aparece una cruz visible sobre el punto. Se muestra después de guardar la imagen para no quedar dentro de la captura.
- El punto inicial, si todavía no se configuró, es 75% horizontal y 50% vertical.

## Ciclo
1. Ocultar el control flotante.
2. Capturar la pantalla y recortar bandas exteriores casi negras detectadas en los bordes.
3. Guardar la imagen en Pictures/AutoCapture.
4. Volver a mostrar el control y marcar el punto elegido.
5. Ejecutar el toque de Accesibilidad y esperar el intervalo configurado.
6. Repetir hasta detener.

## Limitaciones que requieren prueba real
El recorte automático detecta únicamente bandas exteriores casi negras y uniformes. No puede inferir de forma universal qué parte de una pantalla es contenido útil si no hay un borde visual claro; en esos casos conserva la imagen completa. La posición se normaliza respecto de la pantalla completa. Debe comprobarse en el dispositivo real que la ventana de selección y MediaProjection informen exactamente las mismas dimensiones, especialmente con barras del sistema o recortes de pantalla.
