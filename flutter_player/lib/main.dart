import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart' show PlatformViewHitTestBehavior;
import 'package:flutter/services.dart';
import 'package:media_kit/media_kit.dart';
import 'package:media_kit_video/media_kit_video.dart';

const MethodChannel _channel = MethodChannel('piliplus_native/player');
const MethodChannel _commandChannel = MethodChannel('piliplus_native/player_commands');
const String _userAgent =
    'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 '
    '(KHTML, like Gecko) Version/15.2 Safari/605.1.15';
const String _referer = 'https://www.bilibili.com';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  debugPrint('PiliPlusPlayer: Dart main entered');
  runApp(const _NativePlayerApp());
}

void _logDiagnostic(String message) {
  debugPrint('PiliPlusPlayer: $message');
  // Use the dedicated background TaskQueue: diagnostic events must still
  // reach the file writer if the Android UI/platform thread is stalled.
  unawaited(
    _commandChannel.invokeMethod<void>('diagnostic', message).catchError((Object error) {
      debugPrint('PiliPlusPlayer: unable to deliver background diagnostic: $error');
    }),
  );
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
  bool _isFullscreen = false;
  int? _videoWidth;
  int? _videoHeight;
  bool _buffering = false;
  bool _controlsVisible = true;
  bool _seeking = false;
  bool _danmakuEnabled = true;
  double _playbackRate = 1.0;
  String _videoTitle = '';
  bool _enableQuickDouble = true;
  int _quickSeekSeconds = 10;
  bool _enableSlideVolumeBrightness = true;
  bool _enableSlideFullscreen = true;
  int _seekDurationSeconds = 90;
  bool _reverseFullscreenGesture = false;
  bool _hardwareDecoding = true;
  bool _longPressBoost = false;
  double? _longPressOriginalRate;
  double? _horizontalDragWidth;
  int? _horizontalDragStartMs;
  int? _horizontalDragPreviewMs;
  Offset? _playerGestureStartPoint;
  String? _playerGestureType;
  double? _playerGestureStartLevel;
  double? _playerGestureHeight;
  String? _verticalGestureLabel;
  double _gestureVolume = 0.5;
  double _gestureBrightness = 0.5;
  int _positionMs = 0;
  int _durationMs = 0;
  String? _error;
  Timer? _hideControlsTimer;
  Timer? _loadTimeoutTimer;
  Timer? _bufferingTimeoutTimer;
  Timer? _statePublishTimer;
  Timer? _uiRefreshTimer;
  // Keep the thin progress line alive independently from the fading controls.
  Timer? _hiddenProgressTimer;
  int _hiddenProgressSampleCount = 0;
  int _lastHostStatePublishMs = 0;
  int _lastUiRefreshMs = 0;
  static const int _hostStatePublishIntervalMs = 250;
  static const int _uiRefreshIntervalMs = 50;
  int _loadGeneration = 0;
  int _lastReportedErrorGeneration = -1;
  Future<void>? _playerInitialization;
  Future<void> _openQueue = Future<void>.value();
  Timer? _mpvErrorRecoveryTimer;
  String? _pendingMpvError;
  bool _hostDisposed = false;
  bool _hostCommandLoopStarted = false;
  Timer? _commandLoopHeartbeat;
  int _commandPollCount = 0;
  bool _commandPollPending = false;

  @override
  void initState() {
    super.initState();
    // Native playback commands are received through the dedicated
    // background-task-queue long-poll channel, not this UI channel.
    unawaited(_loadSystemLevels());

    // Let the Android detail screen become visible before loading MPV.
    // Native playback initialization is deferred until the first hostPlay.
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      if (!mounted) return;
      await _loadPlayerSettings();
      if (!mounted) return;
      setState(() => _ready = true);
      try {
        await _channel.invokeMethod<void>('ready');
        _startHostCommandLoop();
        // Cold-start MPV and the Android video output plugin while the
        // detail page is still loading metadata. The first hostPlay then
        // reuses this fully initialized player instead of racing startup.
        unawaited(_warmUpPlayer());
      } catch (error) {
        debugPrint('Unable to notify Android host that Flutter is ready: $error');
        _logDiagnostic('COMMAND_LOOP unable to announce ready: $error');
      }
    });
  }

  Future<void> _warmUpPlayer() async {
    if (_hostDisposed) return;
    final warmup = Stopwatch()..start();
    _logDiagnostic('PLAYER_WARMUP begin');
    try {
      await _ensurePlayer();
      if (_hostDisposed) return;
      _logDiagnostic('PLAYER_WARMUP completed elapsedMs=${warmup.elapsedMilliseconds}');
    } catch (error, stack) {
      // Do not begin a silent video-only fallback. The first real play
      // request will retry initialization and report the concrete failure.
      _logDiagnostic('PLAYER_WARMUP failed elapsedMs=${warmup.elapsedMilliseconds}: $error\\n$stack');
    }
  }

  Future<void> _loadPlayerSettings() async {
    try {
      final values = await _channel.invokeMapMethod<String, dynamic>('getPlayerSettings');
      if (!mounted || values == null) return;
      setState(() {
        _enableQuickDouble = values['enableQuickDouble'] as bool? ?? true;
        _quickSeekSeconds = ((values['quickSeekSeconds'] as num?)?.toInt() ?? 10).clamp(5, 15).toInt();
        _enableSlideVolumeBrightness = values['enableSlideVolumeBrightness'] as bool? ?? true;
        _enableSlideFullscreen = values['enableSlideFullscreen'] as bool? ?? true;
        _seekDurationSeconds = ((values['seekDurationSeconds'] as num?)?.toInt() ?? 90).clamp(25, 100).toInt();
        _reverseFullscreenGesture = values['reverseFullscreenGesture'] as bool? ?? false;
        _hardwareDecoding = values['hardwareDecoding'] as bool? ?? true;
        _danmakuEnabled = values['danmakuEnabled'] as bool? ?? true;
      });
      _logDiagnostic(
        'PLAYER_SETTINGS loaded quickDouble=$_enableQuickDouble quickSeek=$_quickSeekSeconds '
        'sideGestures=$_enableSlideVolumeBrightness centerFullscreen=$_enableSlideFullscreen '
        'seekRange=$_seekDurationSeconds reverseFullscreen=$_reverseFullscreenGesture '
        'hardwareDecoding=$_hardwareDecoding danmakuEnabled=$_danmakuEnabled'
      );
    } catch (error, stack) {
      _logDiagnostic('PLAYER_SETTINGS load failed: $error\\n$stack');
    }
  }

  Future<void> _loadSystemLevels() async {
    try {
      final volume = await _channel.invokeMethod<double>('getSystemVolume');
      final brightness = await _channel.invokeMethod<double>('getScreenBrightness');
      if (!mounted) return;
      setState(() {
        if (volume != null) _gestureVolume = volume.clamp(0.0, 1.0).toDouble();
        if (brightness != null) _gestureBrightness = brightness.clamp(0.0, 1.0).toDouble();
      });
    } catch (error) {
      debugPrint('Unable to read system volume/brightness: $error');
    }
  }
  Future<void> _ensurePlayer() async {
    if (_hostDisposed) throw StateError('播放器视图已经释放');
    if (_player != null) return;
    final pending = _playerInitialization;
    if (pending != null) {
      await pending;
      if (_hostDisposed) throw StateError('播放器视图已经释放');
      return;
    }

    final initialization = _createPlayer();
    _playerInitialization = initialization;
    try {
      await initialization;
    } finally {
      if (identical(_playerInitialization, initialization)) {
        _playerInitialization = null;
      }
    }
  }

  Future<void> _createPlayer() async {
    final overall = Stopwatch()..start();
    _logDiagnostic('MPV_CREATE begin; initializing media_kit');
    MediaKit.ensureInitialized();
    _logDiagnostic('MPV_CREATE MediaKit.ensureInitialized completed');
    _logDiagnostic('MPV_CREATE Player.create begin');
    final player = await Player.create(
      configuration: const PlayerConfiguration(
        logLevel: MPVLogLevel.warn,
        options: <String, String>{
          'video-sync': 'display-resample',
          'autosync': '30',
        },
      ),
    );
    _logDiagnostic('MPV_CREATE Player.create completed elapsedMs=${overall.elapsedMilliseconds}');
    if (_hostDisposed) {
      await player.dispose();
      throw StateError('播放器视图已在初始化过程中释放');
    }
    _player = player;
    try {
      _logDiagnostic('MPV_CREATE VideoController.create begin');
      final controller = await VideoController.create(
        player,
        configuration: VideoControllerConfiguration(
          enableHardwareAcceleration: _hardwareDecoding,
          hwdec: _hardwareDecoding ? 'mediacodec,auto-safe' : 'no',
        ),
      );
      _videoController = controller;
      _logDiagnostic('MPV_CREATE VideoController.create completed totalElapsedMs=${overall.elapsedMilliseconds}');
      player.setMediaHeader(userAgent: _userAgent, referer: _referer);

      // The pinned media_kit fork exposes the oriented video dimensions
      // through PlayerStream.size rather than separate width/height streams.
      _subscriptions.add(player.stream.size.listen((value) {
        _videoWidth = value.$1;
        _videoHeight = value.$2;
        _logDiagnostic('MPV_VIDEO_SIZE width=$_videoWidth height=$_videoHeight');
      }));
      _subscriptions.add(player.stream.playing.listen((value) {
        _logDiagnostic('MPV_STATE playing=$value');
        _playing = value;
        if (value) {
          _error = null;
          _hideControlsSoon();
        }
        // The original player does not reveal controls on pause. Its hidden
        // progress behavior depends on showControls, not on playing/paused.
        _syncHiddenProgressRefresh();
        _publishState(force: true);
      }));
      _subscriptions.add(player.stream.buffering.listen((value) {
        _logDiagnostic('MPV_STATE buffering=$value');
        _buffering = value;
        _syncHiddenProgressRefresh();
        if (value) {
          _armBufferingTimeout(_loadGeneration);
        } else {
          _bufferingTimeoutTimer?.cancel();
          _bufferingTimeoutTimer = null;
        }
        _publishState(force: true);
      }));
      _subscriptions.add(player.stream.position.listen((value) {
        if (!_seeking) _positionMs = value.inMilliseconds.clamp(0, 1 << 62);
        // The hidden progress indicator is independent of the control overlay.
        // Rebuild it directly from MPV's position events while controls are faded.
        if (!_controlsVisible) _scheduleUiRefresh(force: true);
        if (value.inMilliseconds > 0 && _mpvErrorRecoveryTimer != null) {
          _logDiagnostic('MPV_ERROR recovered by playback progress positionMs=${value.inMilliseconds}');
          _mpvErrorRecoveryTimer?.cancel();
          _mpvErrorRecoveryTimer = null;
          _pendingMpvError = null;
        }
        _publishState();
      }));
      _subscriptions.add(player.stream.duration.listen((value) {
        _durationMs = value.inMilliseconds.clamp(0, 1 << 62);
        if (!_controlsVisible) _scheduleUiRefresh(force: true);
        _publishState();
      }));
      _subscriptions.add(player.stream.error.listen((error) {
        _logDiagnostic('MPV_ERROR recoverable stream error=$error');
        _scheduleMpvErrorRecovery(error);
      }));
      _subscriptions.add(player.stream.log.listen((log) {
        if (log.level == 'error' || log.level == 'fatal' || log.level == 'warn') {
          _logDiagnostic('MPV_LOG level=${log.level} prefix=${log.prefix} text=${log.text}');
        }
      }));
      _subscriptions.add(player.stream.tracks.listen((tracks) {
        final audioSummary = tracks.audio
            .map((track) => '${track.id}:${track.codec}:selected=${track.selected}')
            .join(',');
        final selectedAudio = tracks.audio.where((track) => track.selected).map((track) => track.id).join(',');
        _logDiagnostic(
          'MPV_TRACKS audioCount=${tracks.audio.length} selectedAudio=$selectedAudio audio=[${audioSummary}]'
        );
        _channel.invokeMethod<void>('tracks', <String, Object?>{
          'audio': tracks.audio.map(_serializeTrack).toList(),
          'sub': tracks.subtitle.map(_serializeTrack).toList(),
          'video': tracks.video.map(_serializeTrack).toList(),
        });
      }));
      if (mounted) setState(() {});
    } catch (_) {
      _player = null;
      await player.dispose();
      rethrow;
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

  void _startHostCommandLoop() {
    if (_hostCommandLoopStarted || !mounted || _hostDisposed) return;
    _hostCommandLoopStarted = true;
    _logDiagnostic('COMMAND_LOOP started; waiting for native player commands');
    _commandLoopHeartbeat?.cancel();
    _commandLoopHeartbeat = Timer.periodic(const Duration(seconds: 5), (_) {
      _logDiagnostic(
        'COMMAND_LOOP heartbeat polls=$_commandPollCount pending=$_commandPollPending disposed=$_hostDisposed'
      );
    });
    unawaited(_runHostCommandLoop());
  }

  Future<void> _runHostCommandLoop() async {
    var emptyPolls = 0;
    while (mounted && !_hostDisposed) {
      try {
        final pollId = ++_commandPollCount;
        _commandPollPending = true;
        if (pollId <= 3 || pollId % 10 == 0) {
          _logDiagnostic('COMMAND_LOOP poll begin id=$pollId');
        }
        final command = await _commandChannel.invokeMapMethod<String, dynamic>(
          'pollCommand',
        );
        _commandPollPending = false;
        if (pollId <= 3 || command != null || pollId % 10 == 0) {
          _logDiagnostic('COMMAND_LOOP poll returned id=$pollId hasCommand=${command != null}');
        }
        if (!mounted || _hostDisposed) break;
        if (command == null) {
          emptyPolls++;
          if (emptyPolls % 20 == 0) {
            _logDiagnostic('COMMAND_LOOP poll responses received count=$emptyPolls');
          }
          await Future<void>.delayed(const Duration(milliseconds: 200));
          continue;
        }
        emptyPolls = 0;
        final method = command['method']?.toString();
        if (method == null || method.isEmpty) {
          _logDiagnostic('COMMAND_LOOP received an empty command');
          await Future<void>.delayed(const Duration(milliseconds: 200));
          continue;
        }
        final arguments = command['arguments'];
        _logDiagnostic('COMMAND_LOOP received command=$method');
        final dispatch = _handleHostCall(MethodCall(method, arguments));
        unawaited(dispatch.catchError((Object error, StackTrace stack) {
          _logDiagnostic('COMMAND_LOOP command=$method failed: $error\\n$stack');
        }));
      } catch (error, stack) {
        _commandPollPending = false;
        if (!mounted || _hostDisposed) break;
        _logDiagnostic('COMMAND_LOOP poll failed: $error\\n$stack');
        await Future<void>.delayed(const Duration(milliseconds: 500));
      }
    }
    _commandLoopHeartbeat?.cancel();
    _commandLoopHeartbeat = null;
    _commandPollPending = false;
    _hostCommandLoopStarted = false;
    _logDiagnostic('COMMAND_LOOP stopped');
  }

  Future<void> _handleHostCall(MethodCall call) async {
    switch (call.method) {
      case 'hostSetTitle':
        if (mounted) {
          setState(() => _videoTitle = call.arguments?.toString() ?? '');
        }
        break;
      case 'hostSetDanmakuEnabled':
        final enabled = call.arguments as bool? ?? true;
        if (mounted && enabled != _danmakuEnabled) {
          setState(() => _danmakuEnabled = enabled);
        }
        break;
      case 'hostSetFullscreen':
        final fullscreen = call.arguments as bool? ?? false;
        if (mounted && fullscreen != _isFullscreen) {
          setState(() => _isFullscreen = fullscreen);
        }
        break;
      case 'hostPlay':
        await _enqueueOpen(Map<String, dynamic>.from(call.arguments as Map));
        break;
      case 'hostStop':
        _endLongPressBoost();
        _loadGeneration++;
        _loadTimeoutTimer?.cancel();
        _bufferingTimeoutTimer?.cancel();
        _mpvErrorRecoveryTimer?.cancel();
        _mpvErrorRecoveryTimer = null;
        _pendingMpvError = null;
        _statePublishTimer?.cancel();
        _statePublishTimer = null;
        _uiRefreshTimer?.cancel();
        _uiRefreshTimer = null;
        _stopHiddenProgressRefresh();
        await _player?.stop();
        _playing = false;
        _buffering = false;
        _positionMs = 0;
        _durationMs = 0;
        _error = null;
        _publishState(force: true);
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
        _hostDisposed = true;
        _commandLoopHeartbeat?.cancel();
        _commandLoopHeartbeat = null;
        _loadGeneration++;
        _hideControlsTimer?.cancel();
        _loadTimeoutTimer?.cancel();
        _bufferingTimeoutTimer?.cancel();
        _mpvErrorRecoveryTimer?.cancel();
        _mpvErrorRecoveryTimer = null;
        _pendingMpvError = null;
        _statePublishTimer?.cancel();
        _statePublishTimer = null;
        _uiRefreshTimer?.cancel();
        _uiRefreshTimer = null;
        _stopHiddenProgressRefresh();
        final initialization = _playerInitialization;
        if (initialization != null) {
          try {
            await initialization;
          } catch (error) {
            debugPrint('Player initialization ended during dispose: $error');
          }
        }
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

  Future<void> _enqueueOpen(Map<String, dynamic> args) {
    final next = _openQueue.then((_) => _open(args));
    _openQueue = next;
    return next;
  }

  void _scheduleMpvErrorRecovery(String message) {
    _pendingMpvError = message;
    _mpvErrorRecoveryTimer?.cancel();
    final generation = _loadGeneration;
    _logDiagnostic('MPV_ERROR deferred recovery check scheduled generation=$generation');

    // media_kit maps FFmpeg log-level=error messages to stream.error, including
    // transient TLS reconnects and initial MediaCodec surface negotiation.
    // Give the current source time to reconnect and render before switching CDN.
    _mpvErrorRecoveryTimer = Timer(const Duration(seconds: 2), () {
      if (!mounted || _hostDisposed || generation != _loadGeneration) return;
      final error = _pendingMpvError;
      _mpvErrorRecoveryTimer = null;
      _pendingMpvError = null;
      if (error == null) return;
      // Only elapsed media position confirms decoding/playback recovery.
      // MPV may report playing=true and a known duration even while the
      // MediaCodec output Surface is still unavailable.
      if (_positionMs > 0) {
        _logDiagnostic(
          'MPV_ERROR ignored after recovery generation=$generation positionMs=$_positionMs durationMs=$_durationMs'
        );
        return;
      }
      _logDiagnostic(
        'MPV_ERROR still failing after grace period generation=$generation buffering=$_buffering positionMs=$_positionMs message=$error'
      );
      _reportError('MPV 启动后持续失败：$error');
    });
  }

  Future<void> _open(Map<String, dynamic> args) async {
    if (_hostDisposed) return;
    final openStopwatch = Stopwatch()..start();
    final openKind = args['kind']?.toString() ?? 'network';
    _logDiagnostic('HOST_PLAY begin generation=${_loadGeneration + 1} kind=$openKind');
    _endLongPressBoost();
    final generation = ++_loadGeneration;
    _mpvErrorRecoveryTimer?.cancel();
    _mpvErrorRecoveryTimer = null;
    _pendingMpvError = null;
    _lastReportedErrorGeneration = -1;
    _loadTimeoutTimer?.cancel();
    _bufferingTimeoutTimer?.cancel();
    _error = null;
    _buffering = true;
    _playing = false;
    _positionMs = 0;
    _durationMs = 0;
    _videoWidth = null;
    _videoHeight = null;
    _showControls();
    _publishState(force: true);

    try {
      _logDiagnostic('HOST_PLAY ensurePlayer begin');
      await _ensurePlayer();
      _logDiagnostic('HOST_PLAY ensurePlayer completed elapsedMs=${openStopwatch.elapsedMilliseconds}');
      final player = _player;
      if (player == null) throw StateError('MPV 播放器初始化后不可用');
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
          // Match original PiliPlus: add each DURL part's duration to the EDL timeline.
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
      _logDiagnostic('MPV_OPEN stop begin');
      await player.stop();
      _logDiagnostic('MPV_OPEN stop completed elapsedMs=${openStopwatch.elapsedMilliseconds}');
      _logDiagnostic('MPV_OPEN open begin kind=$kind sourceLength=${source.length} videoUrlLength=${(args['videoUrl']?.toString() ?? '').length} audioUrlLength=${(args['audioUrl']?.toString() ?? '').length} audioRequested=${(args['audioUrl']?.toString() ?? '').isNotEmpty}');
      await player.open(Media(source, extras: extras), play: false);
      _logDiagnostic('MPV_OPEN open completed elapsedMs=${openStopwatch.elapsedMilliseconds}');
      if (generation != _loadGeneration) {
        _logDiagnostic('MPV_OPEN ignored stale generation=$generation current=$_loadGeneration');
        return;
      }
      _logDiagnostic('MPV_OPEN play begin');
      await player.play();
      _logDiagnostic('MPV_OPEN play completed totalElapsedMs=${openStopwatch.elapsedMilliseconds}');
      _logDiagnostic('MPV_AUDIO open accepted audioRequested=${(args['audioUrl']?.toString() ?? '').isNotEmpty}');

      _loadTimeoutTimer = Timer(const Duration(seconds: 20), () {
        if (!mounted || generation != _loadGeneration) return;
        if (_durationMs <= 0 && !_playing) {
          _logDiagnostic('MPV_TIMEOUT media_kit load exceeded 20s generation=$generation');
          _reportError('media_kit 载入超时（20 秒）；请检查网络、CDN 或 MPV 解码日志');
        }
      });
    } catch (error, stack) {
      _logDiagnostic('HOST_PLAY failed elapsedMs=${openStopwatch.elapsedMilliseconds}: $error\\n$stack');
      debugPrint('Flutter media_kit open failed: $error\\n$stack');
      if (generation == _loadGeneration) _reportError('media_kit 打开媒体失败：$error');
    }  }

  void _armBufferingTimeout(int generation) {
    _bufferingTimeoutTimer?.cancel();
    _bufferingTimeoutTimer = Timer(const Duration(seconds: 30), () {
      if (!mounted || generation != _loadGeneration || !_buffering) return;
      _logDiagnostic('MPV_TIMEOUT buffering exceeded 30s generation=$generation');
      _reportError('MPV 连续缓冲超过 30 秒，尝试切换备用线路');
    });
  }
  void _reportError(String message) {
    _mpvErrorRecoveryTimer?.cancel();
    _mpvErrorRecoveryTimer = null;
    _pendingMpvError = null;
    _logDiagnostic('PLAYBACK_ERROR generation=$_loadGeneration message=$message');
    final generation = _loadGeneration;
    if (_lastReportedErrorGeneration == generation) return;
    _lastReportedErrorGeneration = generation;
    _loadTimeoutTimer?.cancel();
    _bufferingTimeoutTimer?.cancel();
    _buffering = false;
    _playing = false;
    _error = message;
    if (mounted) setState(() {});
    _publishState(force: true);
    _channel.invokeMethod<void>('playbackError', <String, Object?>{
      'message': message,
      'generation': generation,
    });
    _publishState();
  }

  void _sendPlaybackStateToHost() {
    _channel.invokeMethod<void>('playbackState', <String, Object?>{
      'paused': !_playing,
      'buffering': _buffering,
      'positionMs': _positionMs,
      'durationMs': _durationMs,
      'controlsVisible': _controlsVisible,
      'playbackRate': _player?.state.rate ?? _playbackRate,
    });
  }

  // MPV can emit position updates many times per second. The native host only
  // needs a small, steady update rate for danmaku and its status label.
  // State transitions are forced immediately; timeline updates are coalesced.
  void _publishState({bool force = false}) {
    if (!mounted) return;
    final now = DateTime.now().millisecondsSinceEpoch;
    final elapsed = now - _lastHostStatePublishMs;
    if (force || _lastHostStatePublishMs == 0 ||
        elapsed >= _hostStatePublishIntervalMs) {
      _statePublishTimer?.cancel();
      _statePublishTimer = null;
      _lastHostStatePublishMs = now;
      _sendPlaybackStateToHost();
    } else if (_statePublishTimer == null) {
      final delay = _hostStatePublishIntervalMs - elapsed;
      _statePublishTimer = Timer(Duration(milliseconds: delay), () {
        _statePublishTimer = null;
        if (!mounted) return;
        _lastHostStatePublishMs = DateTime.now().millisecondsSinceEpoch;
        _sendPlaybackStateToHost();
      });
    }
    _scheduleUiRefresh(force: force);
  }

  void _scheduleUiRefresh({bool force = false}) {
    if (!mounted) return;
    final now = DateTime.now().millisecondsSinceEpoch;
    final elapsed = now - _lastUiRefreshMs;
    if (force || _lastUiRefreshMs == 0 || elapsed >= _uiRefreshIntervalMs) {
      _uiRefreshTimer?.cancel();
      _uiRefreshTimer = null;
      _lastUiRefreshMs = now;
      setState(() {});
    } else if (_uiRefreshTimer == null) {
      final delay = _uiRefreshIntervalMs - elapsed;
      _uiRefreshTimer = Timer(Duration(milliseconds: delay), () {
        _uiRefreshTimer = null;
        if (!mounted) return;
        _lastUiRefreshMs = DateTime.now().millisecondsSinceEpoch;
        setState(() {});
      });
    }
  }

  void _stopHiddenProgressRefresh() {
    _hiddenProgressTimer?.cancel();
    _hiddenProgressTimer = null;
  }

  // Match the original player layout: the progress indicator is a sibling of
  // the control overlay, so it keeps updating after the controls fade out.
  // Sample MPV's live properties while hidden as a fallback to the normal
  // event-driven position stream; both paths feed the same progress state.
  void _syncHiddenProgressRefresh() {
    final shouldRefresh = mounted &&
        !_hostDisposed &&
        !_controlsVisible &&
        _playing &&
        !_buffering &&
        _player != null;
    if (!shouldRefresh) {
      _stopHiddenProgressRefresh();
      return;
    }
    if (_hiddenProgressTimer != null) return;

    _hiddenProgressSampleCount = 0;
    _hiddenProgressTimer = Timer.periodic(
      const Duration(milliseconds: 250),
      (_) {
        if (!mounted || _hostDisposed || _controlsVisible || !_playing || _buffering) {
          _stopHiddenProgressRefresh();
          return;
        }
        final player = _player;
        if (player == null) {
          _stopHiddenProgressRefresh();
          return;
        }

        try {
          final positionText = player.getProperty('time-pos');
          final durationText = player.getProperty('duration');
          final positionSeconds = double.tryParse(positionText);
          final durationSeconds = double.tryParse(durationText);
          _hiddenProgressSampleCount++;
          final shouldLogSample = _hiddenProgressSampleCount % 20 == 0;
          if (positionSeconds == null || !positionSeconds.isFinite) {
            if (shouldLogSample) {
              _logDiagnostic(
                'HIDDEN_PROGRESS invalid MPV properties '
                'time-pos="$positionText" duration="$durationText"'
              );
            }
            return;
          }

          final rawPosition = (positionSeconds * 1000).round();
          final nextPosition = rawPosition < 0 ? 0 : rawPosition;
          final rawDuration = durationSeconds == null || !durationSeconds.isFinite
              ? 0
              : (durationSeconds * 1000).round();
          final nextDuration = rawDuration > 0 ? rawDuration : _durationMs;

          if (nextPosition != _positionMs || nextDuration != _durationMs) {
            setState(() {
              if (!_seeking) _positionMs = nextPosition;
              _durationMs = nextDuration;
            });
          }

          if (shouldLogSample) {
            final fraction = nextDuration > 0
                ? (nextPosition / nextDuration).clamp(0.0, 1.0)
                : 0.0;
            _logDiagnostic(
              'HIDDEN_PROGRESS mpvTimePos=$positionText mpvDuration=$durationText '
              'positionMs=$nextPosition durationMs=$nextDuration '
              'fraction=${fraction.toStringAsFixed(4)} seeking=$_seeking'
            );
          }
        } catch (error) {
          _logDiagnostic('HIDDEN_PROGRESS property read failed: $error');
          _stopHiddenProgressRefresh();
        }
      },
    );
  }

  void _showControls() {
    _hideControlsTimer?.cancel();
    _stopHiddenProgressRefresh();
    if (!_controlsVisible) {
      _controlsVisible = true;
      if (mounted) {
        setState(() {});
        _publishState(force: true);
      }
    }
  }

  void _hideControlsSoon() {
    _hideControlsTimer?.cancel();
    _hideControlsTimer = Timer(const Duration(seconds: 4), () {
      if (!mounted || !_playing) return;
      setState(() => _controlsVisible = false);
      _publishState(force: true);
      _syncHiddenProgressRefresh();
    });
  }

  void _toggleControls() {
    if (_controlsVisible) {
      _hideControlsTimer?.cancel();
      setState(() => _controlsVisible = false);
      _publishState(force: true);
      _syncHiddenProgressRefresh();
    } else {
      _showControls();
      if (_playing) _hideControlsSoon();
    }
  }

  void _beginLongPressBoost() {
    final player = _player;
    if (player == null || !player.state.playing || _longPressOriginalRate != null) return;
    _longPressOriginalRate = player.state.rate;
    unawaited(player.setRate(2.0));
    if (mounted) setState(() => _longPressBoost = true);
  }

  void _endLongPressBoost() {
    final originalRate = _longPressOriginalRate;
    if (originalRate == null) return;
    _longPressOriginalRate = null;
    unawaited(_player?.setRate(originalRate));
    if (mounted) setState(() => _longPressBoost = false);
  }
  // Match original PiliPlus gesture classification: a pan must be clearly
  // horizontal (3:1) or vertical (3:1) before it is assigned an action.
  void _onPlayerPanStart(DragStartDetails details) {
    _playerGestureStartPoint = details.localPosition;
    _playerGestureType = null;
    _playerGestureStartLevel = null;
    _playerGestureHeight = null;
    _horizontalDragWidth = null;
    _horizontalDragStartMs = null;
    _horizontalDragPreviewMs = null;
    _seeking = false;
    _verticalGestureLabel = null;
  }

  bool get _isVerticalVideo {
    final width = _videoWidth;
    final height = _videoHeight;
    return width != null && height != null && width > 0 && height > width;
  }

  Future<void> _requestFullscreen(bool enter) =>
      _channel.invokeMethod<void>('fullscreenRequest', <String, Object?>{
        'enter': enter,
        'isVertical': _isVerticalVideo,
      });

  void _onPlayerPanUpdate(DragUpdateDetails details) {
    final startPoint = _playerGestureStartPoint;
    if (startPoint == null) return;
    final box = context.findRenderObject() as RenderBox?;
    if (box == null || box.size.width <= 0 || box.size.height <= 0) return;

    final cumulative = details.localPosition - startPoint;
    final dx = cumulative.dx.abs();
    final dy = cumulative.dy.abs();
    final gesture = _playerGestureType;

    if (gesture == null) {
      if (dx > dy * 3) {
        if (_durationMs <= 0) return;
        _playerGestureType = 'horizontal';
        _horizontalDragWidth = box.size.width;
        _horizontalDragStartMs = _positionMs;
        _horizontalDragPreviewMs = _positionMs;
        _seeking = true;
        _hideControlsTimer?.cancel();
        _showControls();
        if (mounted) setState(() {});
        return;
      }

      if (dy > dx * 3) {
        // Original PiliPlus zones: left = brightness, centre = fullscreen,
        // right = system volume. The zone is locked to the initial touch point.
        final x = startPoint.dx;
        if (x < box.size.width / 3) {
          if (!_enableSlideVolumeBrightness) {
            _playerGestureType = 'disabled';
            return;
          }
          _playerGestureType = 'brightness';
          _playerGestureStartLevel = _gestureBrightness;
          _verticalGestureLabel = '亮度 ${(_gestureBrightness * 100).round()}%';
        } else if (x < box.size.width * 2 / 3) {
          if (!_enableSlideFullscreen) {
            _playerGestureType = 'disabled';
            return;
          }
          _playerGestureType = 'fullscreen';
          _verticalGestureLabel = '全屏手势';
        } else {
          if (!_enableSlideVolumeBrightness) {
            _playerGestureType = 'disabled';
            return;
          }
          _playerGestureType = 'volume';
          _playerGestureStartLevel = _gestureVolume;
          _verticalGestureLabel = '音量 ${(_gestureVolume * 100).round()}%';
        }
        _playerGestureHeight = box.size.height;
        _hideControlsTimer?.cancel();
        if (mounted) setState(() {});
      }
      return;
    }

    if (gesture == 'horizontal') {
      final width = _horizontalDragWidth;
      final startMs = _horizontalDragStartMs;
      if (width == null || width <= 0 || startMs == null || _durationMs <= 0) return;
      // Match PiliPlus sliderDuration: the selected number of seconds spans
      // the full width of the player surface.
      final deltaMs = (details.delta.dx * _seekDurationSeconds * 1000 / width).round();
      _horizontalDragPreviewMs = (
        (_horizontalDragPreviewMs ?? startMs) + deltaMs
      ).clamp(0, _durationMs).toInt();
      if (mounted) setState(() {});
      return;
    }

    final height = _playerGestureHeight;
    if (height == null || height <= 0) return;
    if (gesture == 'brightness') {
      final startLevel = _playerGestureStartLevel ?? _gestureBrightness;
      _gestureBrightness = (startLevel - cumulative.dy / (height * 3))
          .clamp(0.0, 1.0)
          .toDouble();
      _verticalGestureLabel = '亮度 ${(_gestureBrightness * 100).round()}%';
      unawaited(_channel.invokeMethod<void>('setScreenBrightness', _gestureBrightness));
      if (mounted) setState(() {});
    } else if (gesture == 'volume') {
      final startLevel = _playerGestureStartLevel ?? _gestureVolume;
      _gestureVolume = (startLevel - cumulative.dy / (height * 0.5))
          .clamp(0.0, 1.0)
          .toDouble();
      _verticalGestureLabel = '音量 ${(_gestureVolume * 100).round()}%';
      unawaited(_channel.invokeMethod<void>('setSystemVolume', _gestureVolume));
      if (mounted) setState(() {});
    } else if (gesture == 'fullscreen') {
      // Centre-zone swipe follows PiliPlus' optional direction reversal.
      final enterFullscreen = _reverseFullscreenGesture
          ? cumulative.dy > 2.5
          : cumulative.dy < -2.5;
      final exitFullscreen = _reverseFullscreenGesture
          ? cumulative.dy < -2.5
          : cumulative.dy > 2.5;
      if (enterFullscreen) {
        _playerGestureType = 'fullscreen-enter';
        _verticalGestureLabel = '进入全屏';
        unawaited(_requestFullscreen(true));
        if (mounted) setState(() {});
      } else if (exitFullscreen) {
        _playerGestureType = 'fullscreen-exit';
        _verticalGestureLabel = '退出全屏';
        unawaited(_requestFullscreen(false));
        if (mounted) setState(() {});
      }
    }
  }

  void _finishPlayerPan({required bool commitSeek}) {
    if (_playerGestureType == 'horizontal' && commitSeek) {
      final target = _horizontalDragPreviewMs;
      if (target != null) {
        _positionMs = target;
        unawaited(_player?.seek(Duration(milliseconds: target)));
      }
    }
    _playerGestureStartPoint = null;
    _playerGestureType = null;
    _playerGestureStartLevel = null;
    _playerGestureHeight = null;
    _horizontalDragWidth = null;
    _horizontalDragStartMs = null;
    _horizontalDragPreviewMs = null;
    _seeking = false;
    _verticalGestureLabel = null;
    if (mounted) setState(() {});
    if (commitSeek && _playing) _hideControlsSoon();
  }

  void _onPlayerPanEnd(DragEndDetails details) {
    _finishPlayerPan(commitSeek: true);
  }

  void _onPlayerPanCancel() {
    _finishPlayerPan(commitSeek: false);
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
    _mpvErrorRecoveryTimer?.cancel();
    _mpvErrorRecoveryTimer = null;
    _pendingMpvError = null;
    _commandLoopHeartbeat?.cancel();
    _commandLoopHeartbeat = null;
    _statePublishTimer?.cancel();
    _uiRefreshTimer?.cancel();
    _stopHiddenProgressRefresh();
    for (final subscription in _subscriptions) {
      subscription.cancel();
    }
    _channel.setMethodCallHandler(null);
    super.dispose();
  }

  Widget _playerIconButton({
    required IconData icon,
    required String tooltip,
    required VoidCallback onPressed,
  }) {
    return IconButton(
      tooltip: tooltip,
      visualDensity: VisualDensity.compact,
      padding: const EdgeInsets.all(4),
      constraints: const BoxConstraints.tightFor(width: 38, height: 40),
      color: Colors.white,
      iconSize: 22,
      icon: Icon(icon),
      onPressed: onPressed,
    );
  }

  Widget _buildHeaderControls() {
    return Positioned(
      top: 0,
      left: 0,
      right: 0,
      child: IgnorePointer(
        ignoring: !_controlsVisible,
        child: AnimatedOpacity(
          opacity: _controlsVisible ? 1 : 0,
          duration: const Duration(milliseconds: 160),
          child: Container(
            height: 52,
            padding: const EdgeInsets.symmetric(horizontal: 5),
            decoration: const BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [Color(0xcc000000), Color(0x00000000)],
              ),
            ),
            child: Row(
              children: [
                _playerIconButton(
                  icon: Icons.arrow_back,
                  tooltip: '返回',
                  onPressed: () => _channel.invokeMethod<void>('navigateBack'),
                ),
                _playerIconButton(
                  icon: Icons.home_filled,
                  tooltip: '返回主页',
                  onPressed: () => _channel.invokeMethod<void>('navigateHome'),
                ),
                if (MediaQuery.sizeOf(context).width >= 520)
                  Expanded(
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 10),
                      child: Text(
                        _videoTitle,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 14,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                    ),
                  )
                else
                  const Spacer(),
                _playerIconButton(
                  icon: Icons.headphones_outlined,
                  tooltip: '听音频 / 音轨',
                  onPressed: () => _channel.invokeMethod<void>('openAudioTracks'),
                ),
                _playerIconButton(
                  icon: Icons.cast,
                  tooltip: '投屏',
                  onPressed: () => _channel.invokeMethod<void>('cast'),
                ),
                _playerIconButton(
                  icon: _danmakuEnabled ? Icons.subtitles : Icons.subtitles_off,
                  tooltip: _danmakuEnabled ? '关闭弹幕' : '开启弹幕',
                  onPressed: () {
                    final enabled = !_danmakuEnabled;
                    setState(() => _danmakuEnabled = enabled);
                    _channel.invokeMethod<void>('toggleDanmaku', enabled);
                  },
                ),
                _playerIconButton(
                  icon: Icons.picture_in_picture_outlined,
                  tooltip: '画中画',
                  onPressed: () => _channel.invokeMethod<void>('pictureInPicture'),
                ),
                _playerIconButton(
                  icon: Icons.more_vert,
                  tooltip: '更多设置',
                  onPressed: () => _channel.invokeMethod<void>('settings'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildBottomControls() {
    final duration = _durationMs > 0 ? _durationMs : 1;
    final position = _positionMs.clamp(0, duration).toDouble();
    return Positioned(
      left: 0,
      right: 0,
      bottom: 0,
      child: IgnorePointer(
        ignoring: !_controlsVisible,
        child: AnimatedOpacity(
          opacity: _controlsVisible ? 1 : 0,
          duration: const Duration(milliseconds: 160),
          child: Container(
            padding: const EdgeInsets.fromLTRB(8, 14, 8, 5),
            decoration: const BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [Color(0x00000000), Color(0xd9000000)],
              ),
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                SliderTheme(
                  data: SliderTheme.of(context).copyWith(
                    trackHeight: 2.6,
                    activeTrackColor: const Color(0xff8dd5b7),
                    inactiveTrackColor: const Color(0x66ffffff),
                    secondaryActiveTrackColor: const Color(0x998dd5b7),
                    thumbColor: const Color(0xff8dd5b7),
                    overlayColor: const Color(0x338dd5b7),
                    thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 5),
                    overlayShape: const RoundSliderOverlayShape(overlayRadius: 10),
                    trackShape: const RoundedRectSliderTrackShape(),
                  ),
                  child: SizedBox(
                    height: 20,
                    child: Slider(
                      min: 0,
                      max: duration.toDouble(),
                      value: position,
                      onChangeStart: (_) => _seeking = true,
                      onChanged: _durationMs <= 0
                          ? null
                          : (value) => setState(() => _positionMs = value.round()),
                      onChangeEnd: (value) {
                        _seeking = false;
                        _positionMs = value.round();
                        _player?.seek(Duration(milliseconds: value.round()));
                        if (_playing) _hideControlsSoon();
                      },
                    ),
                  ),
                ),
                Row(
                  children: [
                    _playerIconButton(
                      icon: _playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                      tooltip: _playing ? '暂停' : '播放',
                      onPressed: () {
                        final player = _player;
                        if (player == null) return;
                        if (_playing) {
                          player.pause();
                        } else {
                          player.play();
                        }
                        _showControls();
                      },
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 3),
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            _formatTime(_positionMs),
                            style: const TextStyle(color: Colors.white, fontSize: 12, height: 1.1),
                          ),
                          Text(
                            _formatTime(_durationMs),
                            style: const TextStyle(color: Colors.white70, fontSize: 10, height: 1.1),
                          ),
                        ],
                      ),
                    ),
                    _playerIconButton(
                      icon: Icons.skip_previous_rounded,
                      tooltip: '上一集',
                      onPressed: () => _channel.invokeMethod<void>('previous'),
                    ),
                    _playerIconButton(
                      icon: Icons.skip_next_rounded,
                      tooltip: '下一集',
                      onPressed: () => _channel.invokeMethod<void>('next'),
                    ),
                    const Spacer(),
                    _playerIconButton(
                      icon: Icons.format_list_bulleted_rounded,
                      tooltip: '选集',
                      onPressed: () => _channel.invokeMethod<void>('episodes'),
                    ),
                    PopupMenuButton<double>(
                      tooltip: '倍速',
                      requestFocus: false,
                      initialValue: _playbackRate,
                      color: const Color(0xcc000000),
                      // Keep the menu alive while the user is choosing a rate.
                      // The player normally hides its controls after four seconds.
                      onOpened: () => _hideControlsTimer?.cancel(),
                      onSelected: (_) {
                        if (_playing) _hideControlsSoon();
                      },
                      onCanceled: () {
                        if (_playing) _hideControlsSoon();
                      },
                      itemBuilder: (context) => [0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 3.0]
                          .map((rate) => PopupMenuItem<double>(
                                height: 35,
                                padding: const EdgeInsets.only(left: 30),
                                value: rate,
                                onTap: () {
                                  setState(() => _playbackRate = rate);
                                  _player?.setRate(rate);
                                },
                                child: Text(
                                  '${rate.toStringAsFixed(rate == rate.roundToDouble() ? 1 : 2)}X',
                                  style: const TextStyle(color: Colors.white, fontSize: 13),
                                ),
                              ))
                          .toList(),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 8),
                        child: Text(
                          '${_playbackRate.toStringAsFixed(1)}X',
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 15,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ),
                    _playerIconButton(
                      icon: _isFullscreen
                          ? Icons.fullscreen_exit_rounded
                          : Icons.fullscreen_rounded,
                      tooltip: _isFullscreen ? '退出全屏' : '全屏',
                      onPressed: () => _channel.invokeMethod<void>(
                        'fullscreen',
                        <String, Object?>{'isVertical': _isVerticalVideo},
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildHiddenProgress() {
    if (_durationMs <= 0) return const SizedBox.shrink();
    final progress = (_positionMs / _durationMs).clamp(0.0, 1.0);
    return Positioned(
      left: 0,
      right: 0,
      bottom: 0,
      child: IgnorePointer(
        child: SizedBox(
          height: 2,
          child: LayoutBuilder(
            builder: (context, constraints) {
              final playedWidth = constraints.maxWidth * progress;
              return Stack(
                fit: StackFit.expand,
                children: [
                  const ColoredBox(color: Color(0x44ffffff)),
                  if (playedWidth > 0)
                    Align(
                      alignment: Alignment.centerLeft,
                      child: SizedBox(
                        width: playedWidth,
                        child: const ColoredBox(color: Color(0xff8dd5b7)),
                      ),
                    ),
                ],
              );
            },
          ),
        ),
      ),
    );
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
            IgnorePointer(
              child: AndroidView(
                viewType: 'piliplus_native/danmaku',
                layoutDirection: TextDirection.ltr,
                hitTestBehavior: PlatformViewHitTestBehavior.transparent,
                creationParams: const <String, Object?>{},
                creationParamsCodec: const StandardMessageCodec(),
              ),
            ),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: _toggleControls,
              onPanStart: _onPlayerPanStart,
              onPanUpdate: _onPlayerPanUpdate,
              onPanEnd: _onPlayerPanEnd,
              onPanCancel: _onPlayerPanCancel,
              onLongPressStart: (_) => _beginLongPressBoost(),
              onLongPressEnd: (_) => _endLongPressBoost(),
              onLongPressCancel: _endLongPressBoost,
              onDoubleTapDown: (details) {
                final box = context.findRenderObject() as RenderBox?;
                if (box == null || box.size.width <= 0) return;
                // Original PiliPlus: left/right double tap seeks; disabling
                // the option makes a double tap anywhere toggle play/pause.
                final x = details.localPosition.dx / box.size.width;
                final player = _player;
                if (_enableQuickDouble && x < 0.25) {
                  _seekBy(-_quickSeekSeconds * 1000);
                } else if (_enableQuickDouble && x > 0.75) {
                  _seekBy(_quickSeekSeconds * 1000);
                } else if (player != null) {
                  if (_playing) {
                    player.pause();
                  } else {
                    player.play();
                  }
                }
                _showControls();
                if (_playing) _hideControlsSoon();
              },
              child: const SizedBox.expand(),
            ),
            if (_verticalGestureLabel != null)
              Positioned.fill(
                child: IgnorePointer(
                  child: Center(
                    child: DecoratedBox(
                      decoration: const BoxDecoration(
                        color: Color(0xaa000000),
                        borderRadius: BorderRadius.all(Radius.circular(10)),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
                        child: Text(
                          _verticalGestureLabel!,
                          style: const TextStyle(color: Colors.white, fontSize: 18),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            if (_horizontalDragPreviewMs != null)
              Positioned(
                left: 0,
                right: 0,
                top: 0,
                bottom: 0,
                child: Center(
                  child: DecoratedBox(
                    decoration: const BoxDecoration(
                      color: Color(0xaa000000),
                      borderRadius: BorderRadius.all(Radius.circular(10)),
                    ),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
                      child: Text(
                        _formatTime(_horizontalDragPreviewMs!),
                        style: const TextStyle(color: Colors.white, fontSize: 18),
                      ),
                    ),
                  ),
                ),
              ),
            if (_longPressBoost)
              const Positioned(
                top: 22,
                left: 0,
                right: 0,
                child: Center(
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      color: Color(0xaa000000),
                      borderRadius: BorderRadius.all(Radius.circular(18)),
                    ),
                    child: Padding(
                      padding: EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                      child: Text('2.0x 倍速', style: TextStyle(color: Colors.white, fontSize: 13)),
                    ),
                  ),
                ),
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
            _buildHeaderControls(),
            _buildBottomControls(),
            if (!_ready)
              const Center(child: CircularProgressIndicator(strokeWidth: 2.4)),
          ],
        ),
      ),
    );
  }

}
