package moe.chenxy.oppopods.utils.miuiStrongToast.data

object OppoPodsAction {
    // Advisory routing only. Neither flag grants access to device controls.
    const val EXTRA_MILINK_SNAPSHOT = "milink_snapshot"
    const val EXTRA_AFTER_UI_INIT = "after_ui_init"
    const val EXTRA_TRACKED_PODS = "tracked_pods"
    const val ACTION_PODS_UI_INIT = "chen.action.oppopods.ui_init"
    const val ACTION_PODS_UI_CLOSED = "chen.action.oppopods.ui_closed"
    const val ACTION_MODULE_BLUETOOTH_SERVICE_ALIVE = "chen.action.oppopods.module_bluetooth_service_alive"
    const val EXTRA_LE_AUDIO_ADDRESSES = "le_audio_addresses"
    const val ACTION_PODS_CONNECTED = "chen.action.oppopods.pods_connected"
    const val ACTION_PODS_CONNECTION_POPUP = "chen.action.oppopods.pods_connection_popup"
    const val EXTRA_POPUP_FALLBACK = "oppopods.popup_fallback"
    const val ACTION_NATIVE_POPUP_SHOW = "chen.action.oppopods.native_popup_show"
    const val ACTION_NATIVE_POPUP_UPDATE = "chen.action.oppopods.native_popup_update"
    const val ACTION_NATIVE_POPUP_CLOSE = "chen.action.oppopods.native_popup_close"
    const val EXTRA_CONNECTION_POPUP_EVENT_TIME = "connection_popup_event_time"
    const val EXTRA_CASE_REOPEN_TIME = "case_reopen_time"
    const val ACTION_PODS_ARTWORK_COLOR = "chen.action.oppopods.pods_artwork_color"
    const val ACTION_PODS_DISCONNECTED = "chen.action.oppopods.pods_disconnected"
    const val ACTION_CONNECT_POD_REQUEST = "chen.action.oppopods.connect_pod_request"
    const val ACTION_BLE_PRECONNECT_HINT = "chen.action.oppopods.ble_preconnect_hint"
    const val ACTION_BLE_CASE_CLOSED = "chen.action.oppopods.ble_case_closed"
    const val EXTRA_CASE_EDGE_TIME = "case_edge_time"
    const val EXTRA_COVER_CHECK = "cover_check"
    const val ACTION_DISCONNECT_POD_REQUEST = "chen.action.oppopods.disconnect_pod_request"
    const val ACTION_PODS_CONNECTION_STATE_CHANGED = "chen.action.oppopods.pods_connection_state_changed"
    const val ACTION_PODS_BATTERY_CHANGED = "chen.action.oppopods.pods_battery_changed"
    const val ACTION_PODS_WEAR_STATUS_CHANGED = "chen.action.oppopods.pods_wear_status_changed"
    const val ACTION_ANC_SELECT = "chen.action.oppopods.anc_select"
    const val ACTION_PODS_ANC_CHANGED = "chen.action.oppopods.pods_anc_select"
    const val ACTION_GET_PODS_MAC = "chen.action.oppopods.get_pods_mac"
    const val ACTION_PODS_MAC_RECEIVED = "chen.action.oppopods.get_pods_mac"
    const val ACTION_REFRESH_STATUS = "chen.action.oppopods.refresh_status"
    const val ACTION_GAME_MODE_SET = "chen.action.oppopods.game_mode_set"
    const val ACTION_PODS_GAME_MODE_CHANGED = "chen.action.oppopods.pods_game_mode_changed"
    const val ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET = "chen.action.oppopods.transparency_vocal_enhancement_set"
    const val ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED = "chen.action.oppopods.pods_transparency_vocal_enhancement_changed"
    const val ACTION_SPATIAL_AUDIO_SET = "chen.action.oppopods.spatial_audio_set"
    const val EXTRA_CONFIRM_HI_RES_SWITCH = "confirm_hi_res_switch"
    const val EXTRA_SPATIAL_HI_RES_CONFLICT = "spatial_hi_res_conflict"
    const val EXTRA_SPATIAL_HI_RES_CHECKING = "spatial_hi_res_checking"
    const val ACTION_PODS_SPATIAL_AUDIO_CHANGED = "chen.action.oppopods.pods_spatial_audio_changed"
    const val ACTION_EQ_PRESET_SET = "chen.action.oppopods.eq_preset_set"
    const val ACTION_PODS_EQ_PRESET_CHANGED = "chen.action.oppopods.pods_eq_preset_changed"
    const val ACTION_EQ_PRESET_SAVE = "chen.action.oppopods.eq_preset_save"
    const val ACTION_EQ_PRESET_DELETE = "chen.action.oppopods.eq_preset_delete"
    const val ACTION_PODS_SMART_ANC_LEVEL_CHANGED = "chen.action.oppopods.pods_smart_anc_level_changed"
    const val ACTION_DUAL_DEVICE_CONNECTION_SET = "chen.action.oppopods.dual_device_connection_set"
    const val ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED = "chen.action.oppopods.pods_dual_device_connection_changed"
    const val ACTION_HI_RES_SET = "chen.action.oppopods.hi_res_set"
    const val ACTION_PODS_HI_RES_CHANGED = "chen.action.oppopods.pods_hi_res_changed"
    const val ACTION_CYCLE_ANC = "chen.action.oppopods.cycle_anc"
    const val ACTION_AUTO_GAME_MODE_CHANGED = "chen.action.oppopods.auto_game_mode_changed"
    const val ACTION_RFCOMM_LOG_CONNECT = "chen.action.oppopods.rfcomm_log_connect"
    const val ACTION_RFCOMM_LOG_DISCONNECT = "chen.action.oppopods.rfcomm_log_disconnect"
    const val ACTION_RFCOMM_LOG_CLEAR = "chen.action.oppopods.rfcomm_log_clear"
    const val ACTION_RFCOMM_LOG = "chen.action.oppopods.rfcomm_log"
    const val ACTION_RFCOMM_DEBUG_SEND = "chen.action.oppopods.rfcomm_debug_send"
    // Adaptive模式开关状态变更广播，用于跨进程同步偏好设置（App → com.android.bluetooth / com.xiaomi.bluetooth）
    const val ACTION_ADAPTIVE_MODE_CHANGED = "chen.action.oppopods.adaptive_mode_changed"
    const val ACTION_CONFIG_CHANGED = "chen.action.oppopods.config_changed"
    const val EXTRA_CALIBRATION_PROFILE = "calibration_profile_json"
    const val ACTION_CALIBRATION_COMMAND = "chen.action.oppopods.calibration_command"
    const val ACTION_PODS_CALIBRATION_STATE = "chen.action.oppopods.pods_calibration_state"
    const val EXTRA_CALIBRATION_JSON = "calibration_json"
    const val EXTRA_CALIBRATION_COMMAND = "calibration_command"
    const val EXTRA_CALIBRATION_HEARD = "calibration_heard"
    const val EXTRA_CALIBRATION_LEVEL = "calibration_level"
    const val EXTRA_CALIBRATION_RELEASED = "calibration_released"
    const val EXTRA_CALIBRATION_ENABLED = "calibration_enabled"
    const val EXTRA_CALIBRATION_NAME = "calibration_name"
    const val EXTRA_CALIBRATION_PREVIEW = "calibration_preview"
    const val EXTRA_EQ_ENTRIES_JSON = "eq_entries_json"

    // 第一梯队增强功能控制与状态同步广播
    const val ACTION_PODS_TIER1_STATE_CHANGED = "chen.action.oppopods.pods_tier1_state_changed"
    const val EXTRA_TIER1_STATE_JSON = "tier1_state_json"

    const val ACTION_TIER1_KEY_FUNCTIONS_SET = "chen.action.oppopods.tier1_key_functions_set"
    const val EXTRA_KEY_FUNCTIONS_JSON = "key_functions_json"

    const val ACTION_TIER1_ANC_CYCLE_SET = "chen.action.oppopods.tier1_anc_cycle_set"
    const val EXTRA_ANC_CYCLE_TYPE = "anc_cycle_type"
    const val EXTRA_ANC_CYCLE_MASK = "anc_cycle_mask"

    const val ACTION_TIER1_FIND_DEVICE_SET = "chen.action.oppopods.tier1_find_device_set"
    const val EXTRA_FIND_DEVICE_RINGING = "find_device_ringing"

    const val ACTION_TIER1_PERSONAL_NOISE_ACTION = "chen.action.oppopods.tier1_personal_noise_action"
    const val EXTRA_PERSONAL_NOISE_ACTION = "personal_noise_action"

    const val ACTION_TIER1_FEATURE_SWITCH_SET = "chen.action.oppopods.tier1_feature_switch_set"
    const val EXTRA_FEATURE_ID = "feature_id"
    const val EXTRA_FEATURE_ENABLED = "feature_enabled"

    const val ACTION_TIER1_SMART_CALL_SET = "chen.action.oppopods.tier1_smart_call_set"

    const val ACTION_LINK_WIND_SET = "chen.action.oppopods.link_wind_set"
    const val ACTION_LINK_SOUND_SET = "chen.action.oppopods.link_sound_set"
    const val EXTRA_LINK_BAND = "link_band"
    const val ACTION_TIER1_BASS_ENGINE_SET = "chen.action.oppopods.tier1_bass_engine_set"
    const val EXTRA_BASS_MIN = "bass_min"
    const val EXTRA_BASS_MAX = "bass_max"
    const val EXTRA_BASS_VALUE = "bass_value"

    const val ACTION_TIER1_PROMPT_VOLUME_SET = "chen.action.oppopods.tier1_prompt_volume_set"
    const val EXTRA_PROMPT_VOLUME = "prompt_volume"

    const val ACTION_TIER1_TAP_LEVEL_SET = "chen.action.oppopods.tier1_tap_level_set"
    const val EXTRA_TAP_LEVEL = "tap_level"

    // 第二梯队：进阶管理与维护
    const val ACTION_TIER1_GAME_SOUND_SET = "chen.action.oppopods.tier1_game_sound_set"
    const val EXTRA_GAME_SOUND_TYPE = "game_sound_type"

    const val ACTION_TIER1_CAMERA_SHUTTER_SET = "chen.action.oppopods.tier1_camera_shutter_set"
    const val ACTION_PODS_CAMERA_SHUTTER_TRIGGER = "chen.action.oppopods.pods_camera_shutter_trigger"

    const val ACTION_TIER1_SOURCE_DEVICES_QUERY = "chen.action.oppopods.tier1_source_devices_query"
    const val ACTION_TIER1_MULTI_CONNECT = "chen.action.oppopods.tier1_multi_connect"
    const val EXTRA_MULTI_CONNECT_OPERATION = "multi_connect_operation"
    const val EXTRA_DEVICE_ADDRESS = "device_address"

    const val ACTION_TIER1_PREFERRED_DEVICE_SET = "chen.action.oppopods.tier1_preferred_device_set"
    const val ACTION_TIER1_AUTO_SWITCH_SET = "chen.action.oppopods.tier1_auto_switch_set"

    const val ACTION_TIER1_HEAD_MOTION_SET = "chen.action.oppopods.tier1_head_motion_set"
    const val EXTRA_HEAD_MOTION_TYPE = "head_motion_type"

    const val ACTION_TIER1_FIRMWARE_QUERY = "chen.action.oppopods.tier1_firmware_query"
    const val ACTION_PODS_ALIAS_SET = "chen.action.oppopods.pods_alias_set"
    const val EXTRA_ALIAS = "alias"
    const val ACTION_PODS_CONTROL_FAILURE = "chen.action.oppopods.pods_control_failure"
    const val EXTRA_CHECK_WEAR = "check_earbud_fit"
    const val EXTRA_CONTROL_REJECTED = "control_rejected"
    const val ACTION_PODS_ALIAS_RESULT = "chen.action.oppopods.pods_alias_result"
    const val EXTRA_ALIAS_SUCCESS = "alias_success"

    // 欢律（HeyMelody）SPP 连接协同让出：同一时刻耳机仅允许单个 RFCOMM 客户端连接 0000079A
    const val ACTION_HEYTAP_SPP_YIELD_SET = "chen.action.oppopods.heytap_spp_yield_set"
    const val ACTION_PODS_SPP_YIELD_CHANGED = "chen.action.oppopods.pods_spp_yield_changed"
    const val EXTRA_YIELDED = "yielded"

    // The Bluetooth receiver is exported for cross-process controls. Only trust the
    // framework's shared identity, never a sender label supplied in the extras.
    private val protectedControls = setOf(
        ACTION_EQ_PRESET_SET,
        ACTION_EQ_PRESET_SAVE,
        ACTION_EQ_PRESET_DELETE,
        ACTION_DUAL_DEVICE_CONNECTION_SET,
        ACTION_HI_RES_SET,
        ACTION_RFCOMM_LOG_CONNECT,
        ACTION_RFCOMM_LOG_DISCONNECT,
        ACTION_RFCOMM_LOG_CLEAR,
        ACTION_RFCOMM_DEBUG_SEND,
        ACTION_TIER1_KEY_FUNCTIONS_SET,
        ACTION_TIER1_ANC_CYCLE_SET,
        ACTION_TIER1_FIND_DEVICE_SET,
        ACTION_TIER1_PERSONAL_NOISE_ACTION,
        ACTION_TIER1_FEATURE_SWITCH_SET,
        ACTION_TIER1_SMART_CALL_SET,
        ACTION_LINK_WIND_SET,
        ACTION_LINK_SOUND_SET,
        ACTION_TIER1_BASS_ENGINE_SET,
        ACTION_TIER1_PROMPT_VOLUME_SET,
        ACTION_TIER1_TAP_LEVEL_SET,
        ACTION_TIER1_GAME_SOUND_SET,
        ACTION_TIER1_CAMERA_SHUTTER_SET,
        ACTION_TIER1_SOURCE_DEVICES_QUERY,
        ACTION_TIER1_MULTI_CONNECT,
        ACTION_TIER1_PREFERRED_DEVICE_SET,
        ACTION_TIER1_AUTO_SWITCH_SET,
        ACTION_TIER1_HEAD_MOTION_SET,
        ACTION_TIER1_FIRMWARE_QUERY,
    )

    internal fun acceptsControl(action: String?, senderPackage: String?, appPackage: String): Boolean =
        action !in protectedControls || senderPackage == appPackage ||
            (senderPackage == "com.milink.service" &&
                (action == ACTION_TIER1_FIND_DEVICE_SET || action == ACTION_LINK_WIND_SET))
}
