package me.zhanghai.android.files.settings

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import android.widget.SeekBar
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import me.zhanghai.android.files.R

class GlassSliderPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.preferenceStyle
) : Preference(context, attrs, defStyleAttr) {

    private var minVal = 0
    private var maxVal = 100
    private var stepVal = 5
    private var currentValue = 50

    init {
        layoutResource = R.layout.preference_glass_slider
        isSelectable = false
        val a = context.obtainStyledAttributes(attrs, R.styleable.GlassSliderPreference)
        minVal = a.getInt(R.styleable.GlassSliderPreference_minValue, 0)
        maxVal = a.getInt(R.styleable.GlassSliderPreference_maxValue, 100)
        stepVal = a.getInt(R.styleable.GlassSliderPreference_stepValue, 5).coerceAtLeast(1)
        a.recycle()
        currentValue = (minVal + maxVal) / 2
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any =
        a.getInt(index, (minVal + maxVal) / 2)

    override fun onSetInitialValue(defaultValue: Any?) {
        val def = (defaultValue as? Int) ?: ((minVal + maxVal) / 2)
        currentValue = snapToStep(getPersistedInt(def))
    }

    private fun snapToStep(value: Int): Int {
        val clamped = value.coerceIn(minVal, maxVal)
        val steps = ((clamped - minVal) + stepVal / 2) / stepVal
        return (minVal + steps * stepVal).coerceIn(minVal, maxVal)
    }

    private fun setValueInternal(newValue: Int) {
        val snapped = snapToStep(newValue)
        if (snapped != currentValue) {
            currentValue = snapped
            persistInt(snapped)
            notifyChanged()
        }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val seekBar = holder.findViewById(R.id.seekBar) as? SeekBar ?: return
        val minusBtn = holder.findViewById(R.id.minusButton) as? TextView
        val plusBtn = holder.findViewById(R.id.plusButton) as? TextView

        val stepsCount = ((maxVal - minVal) / stepVal).coerceAtLeast(1)
        seekBar.max = stepsCount
        seekBar.progress = ((currentValue - minVal) / stepVal).coerceIn(0, stepsCount)
        seekBar.isEnabled = isEnabled
        minusBtn?.isEnabled = isEnabled
        plusBtn?.isEnabled = isEnabled

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var pendingValue = currentValue
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    pendingValue = (minVal + progress * stepVal).coerceIn(minVal, maxVal)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}

            override fun onStopTrackingTouch(sb: SeekBar?) {
                setValueInternal(pendingValue)
            }
        })

        minusBtn?.setOnClickListener {
            setValueInternal(currentValue - stepVal)
        }
        plusBtn?.setOnClickListener {
            setValueInternal(currentValue + stepVal)
        }
    }
}
