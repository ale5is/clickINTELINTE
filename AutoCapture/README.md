# AutoCapture

Aplicación Android independiente, compatible desde Android 11 (API 30).

## Preparación inicial
1. Permitir que AutoCapture se muestre sobre otras aplicaciones.
2. Activar AutoCapture en Ajustes > Accesibilidad para permitir pulsaciones fuera de la app.
3. Configurar el punto de pulsación y la zona de recorte.
4. Indicar el intervalo en segundos y pulsar PREPARAR CAPTURA.
5. Aceptar el diálogo de MediaProjection de Android. La aplicación se cierra para volver a la pantalla anterior y deja el control flotante preparado.

La autorización de MediaProjection es explícita y Android no permite concederla silenciosamente. Mientras el servicio preparado siga activo, INICIAR y DETENER en el control flotante no abren MainActivity ni solicitan otro permiso. CERRAR CONTROL termina la sesión; para una nueva sesión se debe volver a preparar el permiso desde AutoCapture.

## Zona de recorte
- CONFIGURAR ZONA DE RECORTE muestra un marco sobre otras aplicaciones.
- Arrastrar dentro del marco lo mueve; arrastrar una esquina cambia su tamaño.
- Al soltar se guarda la selección y el marco queda visible sin interceptar toques.
- El marco se oculta brevemente durante la captura para no aparecer en la imagen y vuelve a mostrarse antes de la pulsación.
- La selección se guarda como proporciones de la pantalla y se reutiliza en todos los ciclos.

## Punto de pulsación
- CONFIGURAR PUNTO DE PULSACIÓN permite guardar la posición de toque.
- La posición se conserva como porcentaje del ancho y alto de pantalla.
- Antes del toque aparece una cruz que indica el objetivo.
- El toque se envía una sola vez y el ciclo solo continúa si Android confirma que el gesto terminó correctamente.

## Ciclo exacto
1. Ocultar el marco y el control flotante.
2. Capturar un frame de pantalla.
3. Recortar la región seleccionada y guardar el JPG en Pictures/AutoCapture.
4. Volver a mostrar el marco.
5. Pulsar una vez en el punto guardado.
6. Esperar el intervalo configurado desde la confirmación del toque.
7. Repetir.

Si falla la captura, el recorte o el guardado, no se pulsa. Tras cinco intentos fallidos el ciclo se pausa. Si Accesibilidad no está conectada o Android cancela/rechaza el gesto, también se pausa en lugar de fingir que el toque ocurrió.

## Límite técnico de Android
MediaProjection entrega un frame del display virtual; la API pública no permite pedir directamente un rectángulo arbitrario de la pantalla física como fuente de captura. Por eso se recibe el frame completo en memoria y se recorta inmediatamente a la región seleccionada antes de comprimir y guardar. El archivo nunca contiene el resto de la pantalla. El marco se oculta durante la lectura para no incluirse en la imagen.

La alineación del marco y del punto de pulsación debe validarse en el dispositivo real, especialmente con barras del sistema, recortes de pantalla y rotación.
