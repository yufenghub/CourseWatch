import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import 'app_theme.dart';
import 'schedule_store.dart';
import 'watch_qr_scan.dart';

class TransferScreen extends StatefulWidget {
  const TransferScreen({super.key, required this.store});
  final ScheduleStore store;
  @override
  State<TransferScreen> createState() => _TransferScreenState();
}

class _TransferScreenState extends State<TransferScreen> {
  static const channel = MethodChannel('coursewatch/native');
  final address = TextEditingController();
  List<Map<String, String>> devices = [];
  String? selected;
  String? bluetoothError;
  String? status;
  bool sending = false;

  @override
  void initState() {
    super.initState();
    refresh();
  }

  @override
  void dispose() {
    address.dispose();
    super.dispose();
  }

  Future<void> refresh() async {
    try {
      final values =
          await channel.invokeListMethod<dynamic>('pairedDevices') ?? [];
      if (!mounted) return;
      setState(() {
        devices = values.map((item) {
          final map = Map<Object?, Object?>.from(item as Map);
          return {'name': '${map['name']}', 'address': '${map['address']}'};
        }).toList();
        bluetoothError = null;
        if (devices.isNotEmpty &&
            !devices.any((e) => e['address'] == selected)) {
          final watches = devices
              .where((e) => e['name']!.toLowerCase().contains('watch'))
              .toList();
          selected = (watches.isNotEmpty
              ? watches.first
              : devices.first)['address'];
        }
      });
    } on PlatformException catch (e) {
      if (mounted) setState(() => bluetoothError = e.message ?? '读取蓝牙设备失败');
    }
  }

  bool get hasCourses {
    if (widget.store.value.lessons.isNotEmpty) return true;
    setState(() => status = '请先在手机课表中添加课程');
    return false;
  }

  Future<void> bluetoothSend() async {
    if (!hasCourses || selected == null) return;
    setState(() {
      sending = true;
      status = '正在连接手表…';
    });
    try {
      final reply = await channel.invokeMethod<String>('sendSchedule', {
        'address': selected,
        'schedule': widget.store.value.toWatchMarkdown(),
      });
      if (!mounted) return;
      setState(
        () => status = reply?.startsWith('OK:') == true
            ? '发送成功：${reply!.substring(3)}'
            : reply?.startsWith('ERROR:') == true
            ? '手表拒绝导入：${reply!.substring(6)}'
            : (reply ?? '没有收到手表回应'),
      );
    } on PlatformException catch (e) {
      if (mounted) setState(() => status = '蓝牙发送失败：${e.message}');
    } finally {
      if (mounted) setState(() => sending = false);
    }
  }

  Future<void> bluetoothTest() async {
    if (selected == null) return;
    setState(() {
      sending = true;
      status = '正在发送临时测试提醒…';
    });
    try {
      final reply = await channel.invokeMethod<String>('sendTestReminder', {
        'address': selected,
      });
      if (!mounted) return;
      setState(
        () => status = reply?.startsWith('OK:') == true
            ? reply!.substring(3)
            : reply?.startsWith('ERROR:') == true
            ? '手表拒绝测试：${reply!.substring(6)}'
            : (reply ?? '没有收到手表回应'),
      );
    } on PlatformException catch (e) {
      if (mounted) setState(() => status = '蓝牙测试失败：${e.message}');
    } finally {
      if (mounted) setState(() => sending = false);
    }
  }

  Future<void> wifiSend() async {
    if (!hasCourses) return;
    var target = address.text.trim();
    if (target.isEmpty) {
      setState(() => status = '请填写手表 Wi‑Fi 接收页显示的地址');
      return;
    }
    if (!target.startsWith('http://') && !target.startsWith('https://')) {
      target = 'http://$target';
    }
    final base = Uri.tryParse(target);
    if (base == null || base.host.isEmpty) {
      setState(() => status = '地址格式不正确');
      return;
    }
    setState(() {
      sending = true;
      status = '正在通过 Wi‑Fi 发送…';
    });
    try {
      final response = await http
          .post(
            base.resolve('/upload'),
            body: {'schedule_text': widget.store.value.toWatchMarkdown()},
          )
          .timeout(const Duration(seconds: 15));
      if (!mounted) return;
      setState(
        () => status = response.statusCode == 200
            ? '发送成功，手表已导入课表'
            : '手表校验未通过（HTTP ${response.statusCode}），请检查课程信息',
      );
    } catch (e) {
      if (mounted) setState(() => status = 'Wi‑Fi 发送失败：$e');
    } finally {
      if (mounted) setState(() => sending = false);
    }
  }

  Future<void> scanAddress() async {
    final scanned = await Navigator.push<String>(
      context,
      MaterialPageRoute(builder: (_) => const WatchQrScan()),
    );
    if (scanned != null && mounted) {
      setState(() {
        address.text = scanned;
        status = '已从手表二维码填入地址';
      });
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('发送到手表')),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 30),
        children: [
          Text(
            '准备发送 ${widget.store.value.courseCount} 门课程 · ${widget.store.value.lessons.length} 个上课时段',
            style: const TextStyle(color: muted),
          ),
          const SizedBox(height: 25),
          sectionLabel('蓝牙直传'),
          softCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  '先在手表打开：课表左滑 → 设置 → 蓝牙接收课表。',
                  style: TextStyle(color: muted, height: 1.45),
                ),
                const SizedBox(height: 14),
                if (bluetoothError != null)
                  Text(
                    bluetoothError!,
                    style: const TextStyle(color: Color(0xFFAF4A3F)),
                  ),
                if (devices.isEmpty)
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 12),
                    child: Text('暂无已配对设备', style: TextStyle(color: ink)),
                  ),
                if (devices.isNotEmpty)
                  DropdownButtonFormField<String>(
                    initialValue: selected,
                    decoration: const InputDecoration(labelText: '选择已配对手表'),
                    items: devices
                        .map(
                          (e) => DropdownMenuItem(
                            value: e['address'],
                            child: Text(
                              e['name']!,
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                        )
                        .toList(),
                    onChanged: (value) => setState(() => selected = value),
                  ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    TextButton.icon(
                      onPressed: refresh,
                      icon: const Icon(Icons.refresh),
                      label: const Text('刷新设备'),
                    ),
                    const Spacer(),
                    FilledButton.icon(
                      onPressed: sending || selected == null
                          ? null
                          : bluetoothSend,
                      icon: const Icon(Icons.bluetooth),
                      label: const Text('发送'),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  onPressed: sending || selected == null ? null : bluetoothTest,
                  icon: const Icon(Icons.notifications_active_outlined),
                  label: const Text('测试手表提醒'),
                ),
                const SizedBox(height: 5),
                const Text(
                  '手表先打开蓝牙接收页。测试通知立即显示，不会覆盖课表。',
                  style: TextStyle(color: muted, fontSize: 12),
                ),
              ],
            ),
          ),
          const SizedBox(height: 27),
          sectionLabel('Wi‑Fi 发送'),
          softCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  '手表打开 Wi‑Fi 接收课表后，输入二维码下方显示的地址。两端需位于同一局域网。',
                  style: TextStyle(color: muted, height: 1.45),
                ),
                const SizedBox(height: 15),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: address,
                        keyboardType: TextInputType.url,
                        decoration: const InputDecoration(
                          labelText: '手表地址',
                          hintText: 'http://192.168.1.2:8765',
                        ),
                      ),
                    ),
                    const SizedBox(width: 9),
                    IconButton.filledTonal(
                      tooltip: '扫描手表二维码',
                      onPressed: scanAddress,
                      icon: const Icon(Icons.qr_code_scanner),
                    ),
                  ],
                ),
                const SizedBox(height: 13),
                Align(
                  alignment: Alignment.centerRight,
                  child: FilledButton.icon(
                    onPressed: sending ? null : wifiSend,
                    icon: const Icon(Icons.wifi),
                    label: const Text('通过 Wi‑Fi 发送'),
                  ),
                ),
              ],
            ),
          ),
          if (status != null) ...[
            const SizedBox(height: 22),
            softCard(
              color: mint,
              child: Row(
                children: [
                  if (sending)
                    const SizedBox(
                      width: 20,
                      height: 20,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  else
                    const Icon(Icons.info_outline, color: sea),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(status!, style: const TextStyle(color: ink)),
                  ),
                ],
              ),
            ),
          ],
        ],
      ),
    ),
  );
}
