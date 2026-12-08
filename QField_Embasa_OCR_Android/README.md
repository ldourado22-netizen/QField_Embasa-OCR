# QField_Embasa OCR

Aplicativo Android auxiliar para reconhecer texto de fotografias offline e copiar o resultado para colar no QField.

## Recursos
- Modos Hidrômetro e Texto geral.
- Captura pela câmera usando CameraX.
- OCR latino com modelo ML Kit bundled (`com.google.mlkit:text-recognition`).
- Resultado editável; seleção de trecho e cópia para a área de transferência.
- Não mantém histórico.
- Fotografia temporária excluída após o processamento.
- Android 9 (API 28) ou superior.

## Offline
O modelo OCR está incluído como dependência bundled no APK. O app não implementa envio de imagens nem solicita permissão INTERNET. A primeira sincronização/compilação requer internet para baixar Gradle e dependências. Depois de instalado, o reconhecimento é local.

## Compilar no Windows
1. Instale Android Studio: https://developer.android.com/studio
2. Extraia este ZIP para `C:\Projetos\QField_Embasa_OCR`.
3. Abra Android Studio > Open e selecione a pasta que contém `settings.gradle.kts`.
4. Aguarde Gradle Sync. Instale Android SDK Platform 36 se solicitado.
5. Escolha Build > Build Bundle(s) / APK(s) > Build APK(s).
6. APK debug: `app\build\outputs\apk\debug\app-debug.apk`.

Para distribuição:
1. Build > Generate Signed Bundle / APK > APK.
2. Crie um keystore e guarde-o com segurança e backup.
3. Selecione release e conclua. Não perca o keystore: ele será necessário para atualizar o app.

## Uso
1. Instale o APK e conceda permissão da câmera.
2. Selecione Hidrômetro ou Texto geral.
3. Enquadre o texto e toque em FOTOGRAFAR E RECONHECER.
4. Revise e corrija o resultado.
5. No modo Texto geral, selecione o trecho desejado no campo de resultado.
6. Toque COPIAR TEXTO, volte ao QField e cole em `Ligacoes_Novas.Hidrometro`.

## Observações
Este ZIP contém o projeto-fonte inicial, não um APK compilado ou testado em aparelhos físicos. O modo Hidrômetro prioriza linhas com dígitos e limita a sugestão inicial a 15 caracteres; revise sempre. OCR pode confundir O/0, I/1, B/8. O pacote é `br.com.embasa.qfieldocr`, independente do QField oficial.
