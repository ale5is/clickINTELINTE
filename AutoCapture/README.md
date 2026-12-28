# AutoCapture

Aplicación Android independiente, compatible desde Android 11 (API 30).

## Preparación inicial
1. Permitir que AutoCapture se muestre sobre otras aplicaciones.
2. Activar AutoCapture en Ajustes > Accesibilidad para permitir pulsaciones fuera de la app.
3. Configurar el punto de pulsación.
4. Indicar el intervalo en segundos y pulsar PREPARAR CAPTURA.
5. Aceptar el diálogo de MediaProjection de Android. La aplicación se cierra para volver a la pantalla anterior y deja el control flotante preparado.

La autorización de MediaProjection es explícita y Android no permite concederla silenciosamente. Mientras el servicio preparado siga activo, INICIAR y DETENER en el control flotante no abren MainActivity ni solicitan otro permiso. CERRAR CONTROL termina la sesión; para una nueva sesión se debe volver a preparar el permiso desde AutoCapture.

## Recorte automático de imagen
- Cada captura se analiza dinámicamente; no hay coordenadas fijas ni selección manual de región.
- Se detecta la banda horizontal central de contenido no negro, separada de la interfaz por las bandas negras.
- Se conserva el ancho completo y el tramo vertical detectado, con solo 1 píxel de margen para proteger los bordes del contenido.
- Si no se identifica una banda suficientemente grande y fiable, no se guarda una imagen dudosa ni se ejecuta el toque.

## Punto de pulsación
- CONFIGURAR PUNTO DE PULSACIÓN permite guardar la posición de toque.
- La posición se conserva como porcentaje del ancho y alto de pantalla.
- Antes del toque aparece una cruz que indica el objetivo.
- El toque se envía una sola vez y el ciclo solo continúa si Android confirma que el gesto terminó correctamente.

## Ciclo exacto
1. Ocultar el control flotante.
2. Capturar un frame de pantalla.
3. Detectar y recortar automáticamente la imagen central, quitando las bandas negras y la interfaz exterior.
4. Guardar y confirmar el JPG en Pictures/AutoCapture.
5. Pulsar una vez en el punto guardado.
6. Esperar el intervalo configurado desde la confirmación del toque.
7. Repetir.

Si falla la captura, el recorte o el guardado, no se pulsa. Tras cinco intentos fallidos el ciclo se pausa. Si Accesibilidad no está conectada o Android cancela/rechaza el gesto, también se pausa en lugar de fingir que el toque ocurrió.

## Límite técnico de Android
MediaProjection entrega un frame del display virtual; la API pública no permite pedir directamente un rectángulo arbitrario de la pantalla física como fuente de captura. Por eso se recibe el frame completo en memoria y se recorta inmediatamente a la región seleccionada antes de comprimir y guardar. El archivo nunca contiene el resto de la pantalla. El control flotante se oculta durante la lectura para no incluirse en la imagen.

La alineación del marco y del punto de pulsación debe validarse en el dispositivo real, especialmente con barras del sistema, recortes de pantalla y rotación.
