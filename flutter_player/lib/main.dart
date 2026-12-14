import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:media_kit/media_kit.dart';
import 'package:media_kit_video/media_kit_video.dart';

const MethodChannel _channel = MethodChannel('piliplus_native/player');
const String _userAgent =
    'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 '
    '(KHTML, like Gecko) Version/15.2 Safari/605.1.15';
const String _referer = 'https://www.bilibili.com';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  MediaKit.ensureInitialized();
  runApp(const _NativePlayerApp());
}

class _NativePlayerApp extends StatefulWidget {
  const _NativePlayerApp();

  @override
  State<_NativePlayerApp> createState() => _NativePlayerAppState();
}

class _NativePlayerAppState extends State<_NativePlayerApp> {
  Player? _player;
  VideoController? _videoController;
  final List<StreamSubscription<dynamic>> _subscriptions = <StreamSubscription<dynamic>>[];
  bool _ready = false;
  bool _playing = false;
  bool _buffering = false;
  bool _controlsVisible = true;
  bool _seeking = false;
  int _positionMs = 0;
  int _durationMs = 0;
  String? _error;
  Timer? _hideControlsTimer;
  Timer? _loadTimeoutTimer;
  Timer? _bufferingTimeoutTimer;
  int _loadGeneration = 0;
  int _lastReportedErrorGeneration = -1;

  @override
  void initState() {
    super.initState();
    _channel.setMethodCallHandler(_handleHostCall);
    _initializePlayer();
  }

  Future<void> _initializePlayer() async {
    try {
      final player = await Player.create(
        configuration: const PlayerConfiguration(
          logLevel: MPVLogLevel.warn,
          options: <String, String>{
            'video-sync': 'display-resample',
            'autosync': '30',
          },
        ),
      );
      _player = player;
      final controller = await VideoController.create(
        player,
        configuration: const VideoControllerConfiguration(
          enableHardwareAcceleration: true,
          androidAttachSurfaceAfterVideoParameters: false,
          hwdec: 'mediacodec,auto-safe',
        ),
      );
      _videoController = controller;
      player.setProperty('force-window', 'no');
      player.setMediaHeader(userAgent: _userAgent, referer: _referer);

      _subscriptions.add(player.stream.playing.listen((value) {
        _playing = value;
        if (value) {
          _error = null;
          _hideControlsSoon();
        } else {
          _showControls();
        }
        _publishState();
      }));
      _subscriptions.add(player.stream.buffering.listen((value) {
        _buffering = value;
        if (value) {
          _armBufferingTimeout(_loadGeneration);
        } else {
          _bufferingTimeoutTimer?.cancel();
          _bufferingTimeoutTimer = null;
        }
        _publishState();
      }));
      _subscriptions.add(player.stream.position.listen((value) {
        if (!_seeking) _positionMs = value.inMilliseconds;
        _publishState();
      }));
      _subscriptions.add(player.stream.duration.listen((value) {
        _durationMs = value.inMilliseconds;
        _publishState();
      }));
      _subscriptions.add(player.stream.error.listen(_reportError));
      // MPV can report end-file/loading failures through its log stream
      // without emitting Player.stream.error. PiliPlus also monitors these
      // error/fatal log records so the host can advance to the next CDN.
      _subscriptions.add(player.stream.log.listen((log) {
        if (log.level == 'error' || log.level == 'fatal') {
          _reportError('MPV ${log.level}: ${log.prefix}: ${log.text}');
        }
      }));
      _subscriptions.add(player.stream.tracks.listen((tracks) {
        _channel.invokeMethod<void>('tracks', <String, Object?>{
          'audio': tracks.audio.map(_serializeTrack).toList(),
          'sub': tracks.subtitle.map(_serializeTrack).toList(),
          'video': tracks.video.map(_serializeTrack).toList(),
        });
      }));

      if (mounted) setState(() => _ready = true);
      await _channel.invokeMethod<void>('ready');
    } catch (error, stack) {
      debugPrint('Flutter media_kit initialization failed: $error\n$stack');
      _reportError('Flutter media_kit 初始化失败：$error');
    }
  }

  Map<String, Object?> _serializeTrack(dynamic track) => <String, Object?>{
        'id': track.id.toString(),
        'title': track.title ?? '',
        'language': track.language ?? '',
        'codec': track.codec ?? '',
        'selected': track.selected == true,
        'external': track is AudioTrack
            ? track.uri
            : track is SubtitleTrack
                ? track.uri
                : false,
      };

  Future<void> _handleHostCall(MethodCall call) async {
    switch (call.method) {
      case 'hostPlay':
        await _open(Map<String, dynamic>.from(call.arguments as Map));
        break;
      case 'hostStop':
        _loadGeneration++;
        _loadTimeoutTimer?.cancel();
        _bufferingTimeoutTimer?.cancel();
        await _player?.stop();
        _playing = false;
        _buffering = false;
        _positionMs = 0;
        _durationMs = 0;
        _error = null;
        _publishState();
        if (mounted) setState(() {});
        break;
      case 'hostPause':
        await _player?.pause();
        break;
      case 'hostResume':
        await _player?.play();
        break;
      case 'hostSeek':
        final target = (call.arguments as num?)?.toInt() ?? 0;
        await _player?.seek(Duration(milliseconds: target < 0 ? 0 : target));
        break;
      case 'hostSetSpeed':
        final speed = (call.arguments as num?)?.toDouble() ?? 1.0;
        await _player?.setRate(speed.clamp(0.25, 4.0).toDouble());
        break;
      case 'hostSelectTrack':
        final args = Map<String, dynamic>.from(call.arguments as Map);
        final type = args['type']?.toString();
        final id = args['id']?.toString() ?? 'no';
        final player = _player;
        if (player == null) break;
        if (type == 'audio') {
          await player.setAudioTrack(id == 'no' ? AudioTrack.no() : AudioTrack(id, null, null));
        } else if (type == 'sub') {
          await player.setSubtitleTrack(
            id == 'no' ? SubtitleTrack.no() : SubtitleTrack(id, null, null),
          );
        }
        break;
      case 'hostSetAspect':
        _player?.setProperty('video-aspect-override', call.arguments?.toString() ?? '-1');
        break;
      case 'hostDispose':
        _loadGeneration++;
        _hideControlsTimer?.cancel();
        _loadTimeoutTimer?.cancel();
        _bufferingTimeoutTimer?.cancel();
        for (final subscription in _subscriptions) {
          await subscription.cancel();
        }
        _subscriptions.clear();
        final player = _player;
        _player = null;
        _videoController = null;
        if (player != null) await player.dispose();
        break;
    }
  }

  Future<void> _open(Map<String, dynamic> args) async {
    final player = _player;
    if (player == null) {
      _reportError('Flutter 播放器尚未初始化');
      return;
    }
    final generation = ++_loadGeneration;
    _lastReportedErrorGeneration = -1;
    _loadTimeoutTimer?.cancel();
    _bufferingTimeoutTimer?.cancel();
    _error = null;
    _buffering = true;
    _playing = false;
    _positionMs = 0;
    _durationMs = 0;
    _showControls();
    if (mounted) setState(() {});

    try {
      final String kind = args['kind']?.toString() ?? 'network';
      late final String source;
      if (kind == 'legacy') {
        final segments = (args['segments'] as List<dynamic>? ?? const <dynamic>[])
            .whereType<Map>()
            .map((segment) => Map<String, dynamic>.from(segment))
            .where((segment) => (segment['url']?.toString() ?? '').isNotEmpty)
            .toList();
        if (segments.isEmpty) throw StateError('没有可用的 DURL 地址');

        if (segments.length == 1) {
          source = segments.first['url'].toString();
        } else {
          // Match PiliPlus PlPlayerController's DURL EDL layout. Every segment
          // must carry its own duration; otherwise MPV cannot reliably build
          // the timeline for multi-part legacy streams.
          final edl = StringBuffer('edl://!no_chapters;');
          for (final segment in segments) {
            final url = segment['url'].toString();
            final durationMs = (segment['durationMs'] as num?)?.toInt() ?? 0;
            edl.write('%${url.length}%$url');
            if (durationMs > 0) {
              final wholeSeconds = durationMs ~/ 1000;
              final fractionalMs = durationMs % 1000;
              final fractionalDigits = fractionalMs % 100 == 0
                  ? 1
                  : fractionalMs % 10 == 0
                      ? 2
                      : 3;
              final fractionalText = fractionalMs
                  .toString()
                  .padLeft(3, '0')
                  .substring(0, fractionalDigits);
              final durationSeconds = fractionalMs == 0
                  ? wholeSeconds.toString()
                  : '$wholeSeconds.$fractionalText';
              edl.write(',length=$durationSeconds');
            }
            edl.write(';');
          }
          source = edl.toString();
        }
      } else {
        final videoUrl = args['videoUrl']?.toString() ?? '';
        final audioUrl = args['audioUrl']?.toString() ?? '';
        if (videoUrl.isEmpty) throw StateError('视频地址为空');
        source = audioUrl.isEmpty
            ? videoUrl
            : 'edl://!no_chapters;%${videoUrl.length}%$videoUrl;!new_stream;!no_chapters;%${audioUrl.length}%$audioUrl';
      }

      final extras = <String, String>{
        'cache': 'yes',
        'cache-secs': '16',
        'demuxer-hysteresis-secs': '10.667',
        'demuxer-max-bytes': '4194304',
        'demuxer-max-back-bytes': '4194304',
        'hr-seek': 'yes',
      };

      // Pinned PiliPlus media_kit opens the EDL URI through MPV's direct
      // loadfile command, not a temporary playlist-file loadlist.
      await player.stop();
      await player.open(Media(source, extras: extras), play: false);
      if (generation != _loadGeneration) return;
      await player.play();

      _loadTimeoutTimer = Timer(const Duration(seconds: 20), () {
        if (!mounted || generation != _loadGeneration) return;
        if (_durationMs <= 0 && !_playing) {
          _reportError('media_kit 载入超时（20 秒）；请检查网络、CDN 或 MPV 解码日志');
        }
      });
    } catch (error, stack) {
      debugPrint('Flutter media_kit open failed: $error\n$stack');
      if (generation == _loadGeneration) _reportError('media_kit 打开媒体失败：$error');
    }
  }

  void _armBufferingTimeout(int generation) {
    _bufferingTimeoutTimer?.cancel();
    _bufferingTimeoutTimer = Timer(const Duration(seconds: 30), () {
      if (!mounted || generation != _loadGeneration || !_buffering) return;
      _reportError('MPV 连续缓冲超过 30 秒，尝试切换备用线路');
    });
  }

  void _reportError(String message) {
    final generation = _loadGeneration;
    if (_lastReportedErrorGeneration == generation) return;
    _lastReportedErrorGeneration = generation;
    _loadTimeoutTimer?.cancel();
    _bufferingTimeoutTimer?.cancel();
    _buffering = false;
    _playing = false;
    _error = message;
    if (mounted) setState(() {});
    _channel.invokeMethod<void>('playbackError', <String, Object?>{
      'message': message,
      'generation': generation,
    });
    _publishState();
  }

  void _publishState() {
    if (!mounted) return;
    _channel.invokeMethod<void>('playbackState', <String, Object?>{
      'paused': !_playing,
      'buffering': _buffering,
      'positionMs': _positionMs,
      'durationMs': _durationMs,
    });
    setState(() {});
  }

  void _showControls() {
    _hideControlsTimer?.cancel();
    if (!_controlsVisible) {
      _controlsVisible = true;
      if (mounted) setState(() {});
    }
  }

  void _hideControlsSoon() {
    _hideControlsTimer?.cancel();
    _hideControlsTimer = Timer(const Duration(seconds: 4), () {
      if (!mounted || !_playing) return;
      setState(() => _controlsVisible = false);
    });
  }

  void _toggleControls() {
    if (_controlsVisible) {
      _hideControlsTimer?.cancel();
      setState(() => _controlsVisible = false);
    } else {
      _showControls();
      if (_playing) _hideControlsSoon();
    }
  }

  void _seekBy(int deltaMs) {
    final player = _player;
    if (player == null || _durationMs <= 0) return;
    final target = (_positionMs + deltaMs).clamp(0, _durationMs).toInt();
    _positionMs = target;
    player.seek(Duration(milliseconds: target));
    _showControls();
    if (_playing) _hideControlsSoon();
  }

  String _formatTime(int milliseconds) {
    final seconds = (milliseconds ~/ 1000).clamp(0, 8640000);
    final hours = seconds ~/ 3600;
    final minutes = (seconds % 3600) ~/ 60;
    final rest = seconds % 60;
    if (hours > 0) {
      return '${hours.toString().padLeft(2, '0')}:${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
    }
    return '${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
  }

  @override
  void dispose() {
    _hideControlsTimer?.cancel();
    _loadTimeoutTimer?.cancel();
    _bufferingTimeoutTimer?.cancel();
    for (final subscription in _subscriptions) {
      subscription.cancel();
    }
    _channel.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controller = _videoController;
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: false),
      home: Scaffold(
        backgroundColor: Colors.black,
        body: Stack(
          fit: StackFit.expand,
          children: [
            if (controller != null)
              Video(
                controller: controller,
                controls: NoVideoControls,
                fit: BoxFit.contain,
                fill: Colors.black,
                wakelock: false,
                pauseUponEnteringBackgroundMode: false,
              )
            else
              const ColoredBox(color: Colors.black),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: _toggleControls,
              onDoubleTapDown: (details) {
                final box = context.findRenderObject() as RenderBox?;
                if (box == null || box.size.width <= 0) return;
                final x = details.localPosition.dx / box.size.width;
                if (x < 0.33) {
                  _seekBy(-5000);
                } else if (x > 0.67) {
                  _seekBy(15000);
                } else {
                  final player = _player;
                  if (player != null) {
                    if (_playing) {
                      player.pause();
                    } else {
                      player.play();
                    }
                  }
                }
                _showControls();
                if (_playing) _hideControlsSoon();
              },
              child: const SizedBox.expand(),
            ),
            if (_buffering)
              const Center(
                child: SizedBox(
                  width: 28,
                  height: 28,
                  child: CircularProgressIndicator(strokeWidth: 2.4),
                ),
              ),
            if (_error != null)
              Positioned(
                left: 16,
                right: 16,
                top: 12,
                child: Text(
                  _error!,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: const TextStyle(color: Colors.white70, fontSize: 11),
                ),
              ),
            if (_controlsVisible)
              Positioned(
                left: 0,
                right: 0,
                bottom: 0,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 2, vertical: 2),
                  decoration: const BoxDecoration(
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: [Colors.transparent, Color(0xcc000000)],
                    ),
                  ),
                  child: Row(
                    children: [
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_previous, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('previous'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: Icon(_playing ? Icons.pause : Icons.play_arrow, color: Colors.white),
                        onPressed: () {
                          final player = _player;
                          if (player == null) return;
                          if (_playing) {
                            player.pause();
                          } else {
                            player.play();
                          }
                        },
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_next, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('next'),
                      ),
                      Expanded(
                        child: Slider(
                          min: 0,
                          max: (_durationMs > 0 ? _durationMs : 1).toDouble(),
                          value: _positionMs.clamp(0, _durationMs > 0 ? _durationMs : 1).toDouble(),
                          onChangeStart: (_) => _seeking = true,
                          onChanged: (value) => setState(() => _positionMs = value.round()),
                          onChangeEnd: (value) {
                            _seeking = false;
                            _player?.seek(Duration(milliseconds: value.round()));
                            if (_playing) _hideControlsSoon();
                          },
                        ),
                      ),
                      Text(
                        '${_formatTime(_positionMs)} / ${_formatTime(_durationMs)}',
                        style: const TextStyle(color: Colors.white, fontSize: 10),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.settings, color: Colors.white, size: 20),
                        onPressed: () => _channel.invokeMethod<void>('settings'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.fullscreen, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('fullscreen'),
                      ),
                    ],
                  ),
                ),
              ),
            if (!_ready)
              const Center(child: CircularProgressIndicator(strokeWidth: 2.4)),
          ],
        ),
      ),
    );
  }
}
), '')
                  .replaceAll(RegExp(r'\\.
      } else {
        final videoUrl = args['videoUrl']?.toString() ?? '';
        final audioUrl = args['audioUrl']?.toString() ?? '';
        if (videoUrl.isEmpty) throw StateError('视频地址为空');
        source = audioUrl.isEmpty
            ? videoUrl
            : 'edl://!no_chapters;%${videoUrl.length}%$videoUrl;!new_stream;!no_chapters;%${audioUrl.length}%$audioUrl';
      }

      final extras = <String, String>{
        'cache': 'yes',
        'cache-secs': '16',
        'demuxer-hysteresis-secs': '10.667',
        'demuxer-max-bytes': '4194304',
        'demuxer-max-back-bytes': '4194304',
        'hr-seek': 'yes',
      };

      // Pinned PiliPlus media_kit opens the EDL URI through MPV's direct
      // loadfile command, not a temporary playlist-file loadlist.
      await player.stop();
      await player.open(Media(source, extras: extras), play: false);
      if (generation != _loadGeneration) return;
      await player.play();

      _loadTimeoutTimer = Timer(const Duration(seconds: 20), () {
        if (!mounted || generation != _loadGeneration) return;
        if (_durationMs <= 0 && !_playing) {
          _reportError('media_kit 载入超时（20 秒）；请检查网络、CDN 或 MPV 解码日志');
        }
      });
    } catch (error, stack) {
      debugPrint('Flutter media_kit open failed: $error\n$stack');
      if (generation == _loadGeneration) _reportError('media_kit 打开媒体失败：$error');
    }
  }

  void _reportError(String message) {
    final generation = _loadGeneration;
    if (_lastReportedErrorGeneration == generation) return;
    _lastReportedErrorGeneration = generation;
    _loadTimeoutTimer?.cancel();
    _buffering = false;
    _playing = false;
    _error = message;
    if (mounted) setState(() {});
    _channel.invokeMethod<void>('playbackError', <String, Object?>{
      'message': message,
      'generation': generation,
    });
    _publishState();
  }

  void _publishState() {
    if (!mounted) return;
    _channel.invokeMethod<void>('playbackState', <String, Object?>{
      'paused': !_playing,
      'buffering': _buffering,
      'positionMs': _positionMs,
      'durationMs': _durationMs,
    });
    setState(() {});
  }

  void _showControls() {
    _hideControlsTimer?.cancel();
    if (!_controlsVisible) {
      _controlsVisible = true;
      if (mounted) setState(() {});
    }
  }

  void _hideControlsSoon() {
    _hideControlsTimer?.cancel();
    _hideControlsTimer = Timer(const Duration(seconds: 4), () {
      if (!mounted || !_playing) return;
      setState(() => _controlsVisible = false);
    });
  }

  void _toggleControls() {
    if (_controlsVisible) {
      _hideControlsTimer?.cancel();
      setState(() => _controlsVisible = false);
    } else {
      _showControls();
      if (_playing) _hideControlsSoon();
    }
  }

  void _seekBy(int deltaMs) {
    final player = _player;
    if (player == null || _durationMs <= 0) return;
    final target = (_positionMs + deltaMs).clamp(0, _durationMs).toInt();
    _positionMs = target;
    player.seek(Duration(milliseconds: target));
    _showControls();
    if (_playing) _hideControlsSoon();
  }

  String _formatTime(int milliseconds) {
    final seconds = (milliseconds ~/ 1000).clamp(0, 8640000);
    final hours = seconds ~/ 3600;
    final minutes = (seconds % 3600) ~/ 60;
    final rest = seconds % 60;
    if (hours > 0) {
      return '${hours.toString().padLeft(2, '0')}:${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
    }
    return '${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
  }

  @override
  void dispose() {
    _hideControlsTimer?.cancel();
    _loadTimeoutTimer?.cancel();
    for (final subscription in _subscriptions) {
      subscription.cancel();
    }
    _channel.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controller = _videoController;
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: false),
      home: Scaffold(
        backgroundColor: Colors.black,
        body: Stack(
          fit: StackFit.expand,
          children: [
            if (controller != null)
              Video(
                controller: controller,
                controls: NoVideoControls,
                fit: BoxFit.contain,
                fill: Colors.black,
                wakelock: false,
                pauseUponEnteringBackgroundMode: false,
              )
            else
              const ColoredBox(color: Colors.black),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: _toggleControls,
              onDoubleTapDown: (details) {
                final box = context.findRenderObject() as RenderBox?;
                if (box == null || box.size.width <= 0) return;
                final x = details.localPosition.dx / box.size.width;
                if (x < 0.33) {
                  _seekBy(-5000);
                } else if (x > 0.67) {
                  _seekBy(15000);
                } else {
                  final player = _player;
                  if (player != null) {
                    if (_playing) {
                      player.pause();
                    } else {
                      player.play();
                    }
                  }
                }
                _showControls();
                if (_playing) _hideControlsSoon();
              },
              child: const SizedBox.expand(),
            ),
            if (_buffering)
              const Center(
                child: SizedBox(
                  width: 28,
                  height: 28,
                  child: CircularProgressIndicator(strokeWidth: 2.4),
                ),
              ),
            if (_error != null)
              Positioned(
                left: 16,
                right: 16,
                top: 12,
                child: Text(
                  _error!,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: const TextStyle(color: Colors.white70, fontSize: 11),
                ),
              ),
            if (_controlsVisible)
              Positioned(
                left: 0,
                right: 0,
                bottom: 0,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 2, vertical: 2),
                  decoration: const BoxDecoration(
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: [Colors.transparent, Color(0xcc000000)],
                    ),
                  ),
                  child: Row(
                    children: [
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_previous, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('previous'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: Icon(_playing ? Icons.pause : Icons.play_arrow, color: Colors.white),
                        onPressed: () {
                          final player = _player;
                          if (player == null) return;
                          if (_playing) {
                            player.pause();
                          } else {
                            player.play();
                          }
                        },
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_next, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('next'),
                      ),
                      Expanded(
                        child: Slider(
                          min: 0,
                          max: (_durationMs > 0 ? _durationMs : 1).toDouble(),
                          value: _positionMs.clamp(0, _durationMs > 0 ? _durationMs : 1).toDouble(),
                          onChangeStart: (_) => _seeking = true,
                          onChanged: (value) => setState(() => _positionMs = value.round()),
                          onChangeEnd: (value) {
                            _seeking = false;
                            _player?.seek(Duration(milliseconds: value.round()));
                            if (_playing) _hideControlsSoon();
                          },
                        ),
                      ),
                      Text(
                        '${_formatTime(_positionMs)} / ${_formatTime(_durationMs)}',
                        style: const TextStyle(color: Colors.white, fontSize: 10),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.settings, color: Colors.white, size: 20),
                        onPressed: () => _channel.invokeMethod<void>('settings'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.fullscreen, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('fullscreen'),
                      ),
                    ],
                  ),
                ),
              ),
            if (!_ready)
              const Center(child: CircularProgressIndicator(strokeWidth: 2.4)),
          ],
        ),
      ),
    );
  }
}
), '');
              edl.write(',length=$seconds');
            }
            edl.write(';');
          }
          source = edl.toString();
        }
      } else {
        final videoUrl = args['videoUrl']?.toString() ?? '';
        final audioUrl = args['audioUrl']?.toString() ?? '';
        if (videoUrl.isEmpty) throw StateError('视频地址为空');
        source = audioUrl.isEmpty
            ? videoUrl
            : 'edl://!no_chapters;%${videoUrl.length}%$videoUrl;!new_stream;!no_chapters;%${audioUrl.length}%$audioUrl';
      }

      final extras = <String, String>{
        'cache': 'yes',
        'cache-secs': '16',
        'demuxer-hysteresis-secs': '10.667',
        'demuxer-max-bytes': '4194304',
        'demuxer-max-back-bytes': '4194304',
        'hr-seek': 'yes',
      };

      // Pinned PiliPlus media_kit opens the EDL URI through MPV's direct
      // loadfile command, not a temporary playlist-file loadlist.
      await player.stop();
      await player.open(Media(source, extras: extras), play: false);
      if (generation != _loadGeneration) return;
      await player.play();

      _loadTimeoutTimer = Timer(const Duration(seconds: 20), () {
        if (!mounted || generation != _loadGeneration) return;
        if (_durationMs <= 0 && !_playing) {
          _reportError('media_kit 载入超时（20 秒）；请检查网络、CDN 或 MPV 解码日志');
        }
      });
    } catch (error, stack) {
      debugPrint('Flutter media_kit open failed: $error\n$stack');
      if (generation == _loadGeneration) _reportError('media_kit 打开媒体失败：$error');
    }
  }

  void _reportError(String message) {
    final generation = _loadGeneration;
    if (_lastReportedErrorGeneration == generation) return;
    _lastReportedErrorGeneration = generation;
    _loadTimeoutTimer?.cancel();
    _buffering = false;
    _playing = false;
    _error = message;
    if (mounted) setState(() {});
    _channel.invokeMethod<void>('playbackError', <String, Object?>{
      'message': message,
      'generation': generation,
    });
    _publishState();
  }

  void _publishState() {
    if (!mounted) return;
    _channel.invokeMethod<void>('playbackState', <String, Object?>{
      'paused': !_playing,
      'buffering': _buffering,
      'positionMs': _positionMs,
      'durationMs': _durationMs,
    });
    setState(() {});
  }

  void _showControls() {
    _hideControlsTimer?.cancel();
    if (!_controlsVisible) {
      _controlsVisible = true;
      if (mounted) setState(() {});
    }
  }

  void _hideControlsSoon() {
    _hideControlsTimer?.cancel();
    _hideControlsTimer = Timer(const Duration(seconds: 4), () {
      if (!mounted || !_playing) return;
      setState(() => _controlsVisible = false);
    });
  }

  void _toggleControls() {
    if (_controlsVisible) {
      _hideControlsTimer?.cancel();
      setState(() => _controlsVisible = false);
    } else {
      _showControls();
      if (_playing) _hideControlsSoon();
    }
  }

  void _seekBy(int deltaMs) {
    final player = _player;
    if (player == null || _durationMs <= 0) return;
    final target = (_positionMs + deltaMs).clamp(0, _durationMs).toInt();
    _positionMs = target;
    player.seek(Duration(milliseconds: target));
    _showControls();
    if (_playing) _hideControlsSoon();
  }

  String _formatTime(int milliseconds) {
    final seconds = (milliseconds ~/ 1000).clamp(0, 8640000);
    final hours = seconds ~/ 3600;
    final minutes = (seconds % 3600) ~/ 60;
    final rest = seconds % 60;
    if (hours > 0) {
      return '${hours.toString().padLeft(2, '0')}:${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
    }
    return '${minutes.toString().padLeft(2, '0')}:${rest.toString().padLeft(2, '0')}';
  }

  @override
  void dispose() {
    _hideControlsTimer?.cancel();
    _loadTimeoutTimer?.cancel();
    for (final subscription in _subscriptions) {
      subscription.cancel();
    }
    _channel.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controller = _videoController;
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: false),
      home: Scaffold(
        backgroundColor: Colors.black,
        body: Stack(
          fit: StackFit.expand,
          children: [
            if (controller != null)
              Video(
                controller: controller,
                controls: NoVideoControls,
                fit: BoxFit.contain,
                fill: Colors.black,
                wakelock: false,
                pauseUponEnteringBackgroundMode: false,
              )
            else
              const ColoredBox(color: Colors.black),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: _toggleControls,
              onDoubleTapDown: (details) {
                final box = context.findRenderObject() as RenderBox?;
                if (box == null || box.size.width <= 0) return;
                final x = details.localPosition.dx / box.size.width;
                if (x < 0.33) {
                  _seekBy(-5000);
                } else if (x > 0.67) {
                  _seekBy(15000);
                } else {
                  final player = _player;
                  if (player != null) {
                    if (_playing) {
                      player.pause();
                    } else {
                      player.play();
                    }
                  }
                }
                _showControls();
                if (_playing) _hideControlsSoon();
              },
              child: const SizedBox.expand(),
            ),
            if (_buffering)
              const Center(
                child: SizedBox(
                  width: 28,
                  height: 28,
                  child: CircularProgressIndicator(strokeWidth: 2.4),
                ),
              ),
            if (_error != null)
              Positioned(
                left: 16,
                right: 16,
                top: 12,
                child: Text(
                  _error!,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: const TextStyle(color: Colors.white70, fontSize: 11),
                ),
              ),
            if (_controlsVisible)
              Positioned(
                left: 0,
                right: 0,
                bottom: 0,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 2, vertical: 2),
                  decoration: const BoxDecoration(
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: [Colors.transparent, Color(0xcc000000)],
                    ),
                  ),
                  child: Row(
                    children: [
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_previous, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('previous'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: Icon(_playing ? Icons.pause : Icons.play_arrow, color: Colors.white),
                        onPressed: () {
                          final player = _player;
                          if (player == null) return;
                          if (_playing) {
                            player.pause();
                          } else {
                            player.play();
                          }
                        },
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.skip_next, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('next'),
                      ),
                      Expanded(
                        child: Slider(
                          min: 0,
                          max: (_durationMs > 0 ? _durationMs : 1).toDouble(),
                          value: _positionMs.clamp(0, _durationMs > 0 ? _durationMs : 1).toDouble(),
                          onChangeStart: (_) => _seeking = true,
                          onChanged: (value) => setState(() => _positionMs = value.round()),
                          onChangeEnd: (value) {
                            _seeking = false;
                            _player?.seek(Duration(milliseconds: value.round()));
                            if (_playing) _hideControlsSoon();
                          },
                        ),
                      ),
                      Text(
                        '${_formatTime(_positionMs)} / ${_formatTime(_durationMs)}',
                        style: const TextStyle(color: Colors.white, fontSize: 10),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.settings, color: Colors.white, size: 20),
                        onPressed: () => _channel.invokeMethod<void>('settings'),
                      ),
                      IconButton(
                        visualDensity: VisualDensity.compact,
                        icon: const Icon(Icons.fullscreen, color: Colors.white),
                        onPressed: () => _channel.invokeMethod<void>('fullscreen'),
                      ),
                    ],
                  ),
                ),
              ),
            if (!_ready)
              const Center(child: CircularProgressIndicator(strokeWidth: 2.4)),
          ],
        ),
      ),
    );
  }
}
