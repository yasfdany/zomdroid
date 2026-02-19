package com.zomdroid.input;

import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GamepadInputHandler implements InputManager.InputDeviceListener {
    private static final String LOG_TAG = GamepadInputHandler.class.getName();
    private static final float AXIS_DEADZONE = 0.15f;
    private static final float TRIGGER_DEADZONE = 0.05f; // Lower for hall effect triggers

    // Known handheld device name patterns
    private static final String[] HANDHELD_DEVICE_PATTERNS = {
            "rg556", "rgc", "rg556", "rg cube", "anbernic",
            "odin", "loki", "aya", "gpd", "retroid",
            "gamepad", "joystick", "controller"
    };

    private final InputManager inputManager;
    private final List<InputDevice> connectedGamepads = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<Integer> knownGamepadIds = new HashSet<>();

    // Track axis states to detect changes
    private float prevAxisLX = 0f;
    private float prevAxisLY = 0f;
    private float prevAxisRX = 0f;
    private float prevAxisRY = 0f;
    private float prevAxisLT = 0f;
    private float prevAxisRT = 0f;

    public GamepadInputHandler(InputManager inputManager) {
        this.inputManager = inputManager;
    }

    public void start() {
        inputManager.registerInputDeviceListener(this, handler);

        // Check for already connected gamepads
        scanForGamepads();
    }

    public void stop() {
        inputManager.unregisterInputDeviceListener(this);
        connectedGamepads.clear();
        knownGamepadIds.clear();
    }

    private void scanForGamepads() {
        int[] deviceIds = inputManager.getInputDeviceIds();
        for (int deviceId : deviceIds) {
            InputDevice device = inputManager.getInputDevice(deviceId);
            if (device != null && isGamepad(device)) {
                onInputDeviceAdded(deviceId);
            }
        }
    }

    private boolean isGamepad(InputDevice device) {
        // Check for standard gamepad sources
        int sources = device.getSources();
        boolean hasGamepadSource = ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD)
                || ((sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK);

        if (hasGamepadSource) {
            return true;
        }

        // Check for handheld device patterns in device name
        String deviceName = device.getName();
        if (deviceName != null) {
            String lowerName = deviceName.toLowerCase();
            for (String pattern : HANDHELD_DEVICE_PATTERNS) {
                if (lowerName.contains(pattern)) {
                    Log.d(LOG_TAG, "Detected handheld device: " + deviceName);
                    return true;
                }
            }
        }

        // Check if device has joystick axes
        if (hasJoystickAxes(device)) {
            return true;
        }

        return false;
    }

    private boolean hasJoystickAxes(InputDevice device) {
        // Check if device has motion ranges for joysticks
        List<InputDevice.MotionRange> ranges = device.getMotionRanges();
        if (ranges != null) {
            for (InputDevice.MotionRange range : ranges) {
                int axis = range.getAxis();
                if (axis == MotionEvent.AXIS_X || axis == MotionEvent.AXIS_Y ||
                        axis == MotionEvent.AXIS_RX || axis == MotionEvent.AXIS_RY ||
                        axis == MotionEvent.AXIS_Z || axis == MotionEvent.AXIS_RZ) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        if (knownGamepadIds.contains(deviceId)) {
            return;
        }

        InputDevice device = inputManager.getInputDevice(deviceId);
        if (device != null && isGamepad(device)) {
            Log.i(LOG_TAG, "Gamepad connected: " + device.getName() + " (ID: " + deviceId + ")");
            connectedGamepads.add(device);
            knownGamepadIds.add(deviceId);
            InputNativeInterface.sendJoystickConnected();
        }
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        knownGamepadIds.remove(deviceId);
        for (int i = 0; i < connectedGamepads.size(); i++) {
            if (connectedGamepads.get(i).getId() == deviceId) {
                Log.i(LOG_TAG, "Gamepad disconnected: ID " + deviceId);
                connectedGamepads.remove(i);
                break;
            }
        }
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
        // Re-scan to handle mode changes (e.g., Xbox mode <-> NS mode on RG556)
        InputDevice device = inputManager.getInputDevice(deviceId);
        if (device != null) {
            boolean isKnown = knownGamepadIds.contains(deviceId);
            boolean isGamepad = isGamepad(device);

            if (!isKnown && isGamepad) {
                onInputDeviceAdded(deviceId);
            } else if (isKnown && !isGamepad) {
                onInputDeviceRemoved(deviceId);
            }
        }
    }

    // D-pad button state tracking
    private boolean dpadUpPressed = false;
    private boolean dpadDownPressed = false;
    private boolean dpadLeftPressed = false;
    private boolean dpadRightPressed = false;

    public boolean handleKeyEvent(KeyEvent event) {
        if (!isGamepadEvent(event)) {
            return false;
        }

        int keyCode = event.getKeyCode();
        boolean isPressed = event.getAction() == KeyEvent.ACTION_DOWN;

        // Handle D-pad buttons separately
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                dpadUpPressed = isPressed;
                sendDpadState();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                dpadDownPressed = isPressed;
                sendDpadState();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                dpadLeftPressed = isPressed;
                sendDpadState();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                dpadRightPressed = isPressed;
                sendDpadState();
                return true;
        }

        GLFWBinding binding = keyCodeToGLFWBinding(keyCode);
        if (binding != null) {
            Log.v(LOG_TAG, "Gamepad button: " + binding + " pressed=" + isPressed);
            handleGamepadBinding(binding, isPressed);
            return true;
        }

        return false;
    }

    private void sendDpadState() {
        int dpadState = 0;
        if (dpadUpPressed) dpadState |= 0x1;
        if (dpadRightPressed) dpadState |= 0x2;
        if (dpadDownPressed) dpadState |= 0x4;
        if (dpadLeftPressed) dpadState |= 0x8;
        InputNativeInterface.sendJoystickDpad(0, (char) dpadState);
    }

    public boolean handleMotionEvent(MotionEvent event) {
        if (!isGamepadEvent(event)) {
            return false;
        }

        // Handle joystick axes
        float axisLX = getAxisValue(event, MotionEvent.AXIS_X);
        float axisLY = getAxisValue(event, MotionEvent.AXIS_Y);
        float axisRX = getAxisValue(event, MotionEvent.AXIS_Z);
        float axisRY = getAxisValue(event, MotionEvent.AXIS_RZ);
        float axisLT = getAxisValue(event, MotionEvent.AXIS_LTRIGGER);
        float axisRT = getAxisValue(event, MotionEvent.AXIS_RTRIGGER);

        // Fallback for triggers on some controllers (hall effect triggers)
        if (axisLT == 0f) {
            axisLT = getAxisValue(event, MotionEvent.AXIS_BRAKE);
        }
        if (axisRT == 0f) {
            axisRT = getAxisValue(event, MotionEvent.AXIS_GAS);
        }

        // Alternative trigger mapping for some controllers
        if (axisLT == 0f) {
            axisLT = getAxisValue(event, MotionEvent.AXIS_RUDDER);
        }
        if (axisRT == 0f) {
            axisRT = getAxisValue(event, MotionEvent.AXIS_THROTTLE);
        }

        // Alternative joystick mappings for some controllers (NS mode, etc.)
        if (axisRX == 0f && axisRY == 0f) {
            axisRX = getAxisValue(event, MotionEvent.AXIS_RX);
            axisRY = getAxisValue(event, MotionEvent.AXIS_RY);
        }

        // Apply deadzone and send axis values
        axisLX = applyDeadzone(axisLX, AXIS_DEADZONE);
        axisLY = applyDeadzone(axisLY, AXIS_DEADZONE);
        axisRX = applyDeadzone(axisRX, AXIS_DEADZONE);
        axisRY = applyDeadzone(axisRY, AXIS_DEADZONE);

        // Hall effect triggers need special handling - ensure they're in 0-1 range
        axisLT = Math.max(0f, Math.min(1f, axisLT));
        axisRT = Math.max(0f, Math.min(1f, axisRT));

        // Send axis values only if changed
        if (axisLX != prevAxisLX) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LX.code, axisLX);
            prevAxisLX = axisLX;
        }
        if (axisLY != prevAxisLY) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LY.code, axisLY);
            prevAxisLY = axisLY;
        }
        if (axisRX != prevAxisRX) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RX.code, axisRX);
            prevAxisRX = axisRX;
        }
        if (axisRY != prevAxisRY) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RY.code, axisRY);
            prevAxisRY = axisRY;
        }
        if (Math.abs(axisLT - prevAxisLT) > TRIGGER_DEADZONE) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LT.code, axisLT);
            prevAxisLT = axisLT;
        }
        if (Math.abs(axisRT - prevAxisRT) > TRIGGER_DEADZONE) {
            InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RT.code, axisRT);
            prevAxisRT = axisRT;
        }

        // Handle D-pad (HAT axes)
        float dpadX = getAxisValue(event, MotionEvent.AXIS_HAT_X);
        float dpadY = getAxisValue(event, MotionEvent.AXIS_HAT_Y);

        int dpadState = 0;
        if (dpadY < -0.5f) dpadState |= 0x1; // UP
        if (dpadX > 0.5f) dpadState |= 0x2;  // RIGHT
        if (dpadY > 0.5f) dpadState |= 0x4;  // DOWN
        if (dpadX < -0.5f) dpadState |= 0x8; // LEFT

        // Always send dpad state
        InputNativeInterface.sendJoystickDpad(0, (char) dpadState);

        return true;
    }

    private float getAxisValue(MotionEvent event, int axis) {
        try {
            return event.getAxisValue(axis);
        } catch (Exception e) {
            return 0f;
        }
    }

    private boolean isGamepadEvent(KeyEvent event) {
        int source = event.getSource();

        // Standard gamepad sources
        if ((source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (source & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD) {
            return true;
        }

        // For built-in handheld controllers, also check keyboard source
        // and verify it's a known gamepad key
        if ((source & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD) {
            int keyCode = event.getKeyCode();
            if (keyCodeToGLFWBinding(keyCode) != null) {
                // Check if this device is in our connected gamepads list
                int deviceId = event.getDeviceId();
                if (deviceId != -1 && knownGamepadIds.contains(deviceId)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean isGamepadEvent(MotionEvent event) {
        int source = event.getSource();

        // Standard joystick/gamepad sources
        if ((source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) {
            return true;
        }

        // Check if this device is a known gamepad
        int deviceId = event.getDeviceId();
        if (deviceId != -1 && knownGamepadIds.contains(deviceId)) {
            return true;
        }

        // For unknown devices, check if they have joystick axes
        InputDevice device = inputManager.getInputDevice(deviceId);
        if (device != null && hasJoystickAxes(device)) {
            return true;
        }

        return false;
    }

    private float applyDeadzone(float value, float deadzone) {
        if (Math.abs(value) < deadzone) {
            return 0f;
        }
        // Rescale the value to use full range after deadzone
        float sign = Math.signum(value);
        return sign * (Math.abs(value) - deadzone) / (1f - deadzone);
    }

    private GLFWBinding keyCodeToGLFWBinding(int keyCode) {
        switch (keyCode) {
            // Standard Android gamepad buttons
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_1:
                return GLFWBinding.GAMEPAD_BUTTON_A;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BUTTON_2:
                return GLFWBinding.GAMEPAD_BUTTON_B;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_BUTTON_3:
                return GLFWBinding.GAMEPAD_BUTTON_X;
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_BUTTON_4:
                return GLFWBinding.GAMEPAD_BUTTON_Y;
            case KeyEvent.KEYCODE_BUTTON_L1:
                return GLFWBinding.GAMEPAD_BUTTON_LB;
            case KeyEvent.KEYCODE_BUTTON_R1:
                return GLFWBinding.GAMEPAD_BUTTON_RB;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BUTTON_C:
                return GLFWBinding.GAMEPAD_BUTTON_BACK;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_BUTTON_MODE:
                return GLFWBinding.GAMEPAD_BUTTON_START;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                return GLFWBinding.GAMEPAD_BUTTON_LSTICK;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                return GLFWBinding.GAMEPAD_BUTTON_RSTICK;
            case KeyEvent.KEYCODE_BUTTON_L2:
                return GLFWBinding.GAMEPAD_LTRIGGER;
            case KeyEvent.KEYCODE_BUTTON_R2:
                return GLFWBinding.GAMEPAD_RTRIGGER;

            // D-pad keys (in case HAT axes don't work on some devices like RG556)
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                // D-pad buttons are handled separately via sendJoystickDpad
                return null;

            default:
                return null;
        }
    }

    private void handleGamepadBinding(GLFWBinding binding, boolean isPressed) {
        if (binding == null) return;

        int ordinal = binding.ordinal();
        if (ordinal >= GLFWBinding.GAMEPAD_MIN_ORDINAL
                && ordinal <= GLFWBinding.GAMEPAD_MAX_ORDINAL) {
            switch (binding) {
                case GAMEPAD_LTRIGGER:
                    InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LT.code, isPressed ? 1f : 0f);
                    break;
                case GAMEPAD_RTRIGGER:
                    InputNativeInterface.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RT.code, isPressed ? 1f : 0f);
                    break;
                default:
                    InputNativeInterface.sendJoystickButton(binding.code, isPressed);
                    break;
            }
        }
    }

    public boolean hasConnectedGamepads() {
        return !connectedGamepads.isEmpty();
    }

    public int getConnectedGamepadCount() {
        return connectedGamepads.size();
    }

    public void rescanGamepads() {
        // Useful for detecting mode changes (Xbox <-> NS mode)
        scanForGamepads();
    }
}
