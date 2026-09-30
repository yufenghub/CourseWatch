import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:mobile_scanner/mobile_scanner.dart';

String? watchAddressFromQr(String raw) {
  var value = raw.trim();
  if (value.isEmpty) return null;
  if (!value.startsWith('http://') && !value.startsWith('https://')) {
    value = 'http://$value';
  }
  final uri = Uri.tryParse(value);
  if (uri == null ||
      uri.host.isEmpty ||
      (uri.scheme != 'http' && uri.scheme != 'https')) {
    return null;
  }
  if (uri.port != 8765 && uri.port != 80 && uri.port != 443) return null;
  return uri.origin;
}

class WatchQrScan extends StatefulWidget {
  const WatchQrScan({super.key});
  @override
  State<WatchQrScan> createState() => _WatchQrScanState();
}

class _WatchQrScanState extends State<WatchQrScan> with WidgetsBindingObserver {
  final controller = MobileScannerController(
    formats: [BarcodeFormat.qrCode],
    autoZoom: true,
    cameraResolution: const Size(1920, 1080),
  );
  bool finished = false;
  String? error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (!controller.value.hasCameraPermission || finished) return;
    if (state == AppLifecycleState.resumed) {
      unawaited(controller.start());
    } else if (state == AppLifecycleState.inactive) {
      unawaited(controller.stop());
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: const Color(0xFF0A1012),
    appBar: AppBar(
      title: const Text('扫描手表二维码'),
      backgroundColor: const Color(0xFF0A1012),
      foregroundColor: Colors.white,
    ),
    body: Stack(
      children: [
        MobileScanner(
          controller: controller,
          tapToFocus: true,
          errorBuilder: (context, scannerError) => Center(
            child: Padding(
              padding: const EdgeInsets.all(30),
              child: Text(
                scannerError.errorCode ==
                        MobileScannerErrorCode.permissionDenied
                    ? '请在系统设置中允许 CourseWatch 使用相机，然后重新打开扫码。'
                    : '相机未能启动，请返回后重新打开扫码。',
                textAlign: TextAlign.center,
                style: const TextStyle(color: Colors.white, fontSize: 16),
              ),
            ),
          ),
          onDetectError: (_, _) {
            if (mounted) setState(() => error = '识别未成功，请轻点画面对焦，再对准二维码。');
          },
          onDetect: (capture) {
            if (finished || !mounted) return;
            for (final barcode in capture.barcodes) {
              final address = watchAddressFromQr(barcode.rawValue ?? '');
              if (address != null) {
                finished = true;
                unawaited(controller.stop());
                HapticFeedback.lightImpact();
                Navigator.pop(context, address);
                return;
              }
            }
            setState(() => error = '二维码中没有手表接收地址');
          },
        ),
        IgnorePointer(
          child: Center(
            child: Container(
              width: 245,
              height: 245,
              decoration: BoxDecoration(
                border: Border.all(color: const Color(0xFF8DE8D8), width: 3),
                borderRadius: BorderRadius.circular(20),
              ),
            ),
          ),
        ),
        Align(
          alignment: Alignment.bottomCenter,
          child: Padding(
            padding: const EdgeInsets.all(30),
            child: Text(
              error ?? '对准手表 Wi‑Fi 接收页上的二维码',
              textAlign: TextAlign.center,
              style: const TextStyle(
                color: Colors.white,
                fontSize: 16,
                fontWeight: FontWeight.w700,
              ),
            ),
          ),
        ),
      ],
    ),
  );
}
