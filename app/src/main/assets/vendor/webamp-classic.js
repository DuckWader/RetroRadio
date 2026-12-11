// Webamp VisPainter and FFTNullsoft, commit 7e73a9b602774a5648a5ff32261efec75307e654.
// Compiled from TypeScript; see WEBAMP-LICENSE.txt and VIS-CLASSIC-LICENSE.txt.
const WebampClassic = (() => {
// The Web Audio API's FFT is bad, so this exists now!
// Taken from https://github.com/WACUP/vis_classic/tree/master/FFTNullsoft
class FFT {
    bitrevtable;
    envelope;
    equalize;
    temp1;
    temp2;
    cossintable;
    // Constants
    static TWO_PI = 6.2831853; // 2 * Math.PI
    static HALF_PI = 1.5707963268; // Math.PI / 2
    constructor() {
        // Assuming these are your hardcoded values:
        const samplesIn = 1024; // hardcoded value
        const samplesOut = 512; // hardcoded value
        const _bEqualize = true; // hardcoded value
        const envelopePower = 1.0; // hardcoded value
        const _mode = false; // hardcoded value
        const NFREQ = samplesOut * 2;
        // Initialize the tables and arrays with hardcoded values
        this.bitrevtable = this.initBitRevTable(NFREQ);
        this.cossintable = this.initCosSinTable(NFREQ);
        this.envelope = this.initEnvelopeTable(samplesIn, envelopePower);
        this.equalize = this.initEqualizeTable(NFREQ, _mode);
        this.temp1 = new Float32Array(NFREQ);
        this.temp2 = new Float32Array(NFREQ);
    }
    initEqualizeTable(NFREQ, _mode) {
        const equalize = new Float32Array(NFREQ / 2);
        let bias = 0.04; // FFT.INITIAL_BIAS
        for (let i = 0; i < NFREQ / 2; i++) {
            const invHalfNfreq = (9.0 - bias) / (NFREQ / 2);
            equalize[i] = Math.log10(1.0 + bias + (i + 1) * invHalfNfreq);
            bias /= 1.0025; // FFT.BIAS_DECAY_RATE
        }
        return equalize;
    }
    initEnvelopeTable(samplesIn, power) {
        const mult = (1.0 / samplesIn) * FFT.TWO_PI;
        const envelope = new Float32Array(samplesIn);
        for (let i = 0; i < samplesIn; i++) {
            envelope[i] = Math.pow(0.5 + 0.5 * Math.sin(i * mult - FFT.HALF_PI), power);
        }
        return envelope;
    }
    initBitRevTable(NFREQ) {
        const bitrevtable = new Array(NFREQ);
        for (let i = 0; i < NFREQ; i++) {
            bitrevtable[i] = i;
        }
        for (let i = 0, j = 0; i < NFREQ; i++) {
            if (j > i) {
                const temp = bitrevtable[i];
                bitrevtable[i] = bitrevtable[j];
                bitrevtable[j] = temp;
            }
            let m = NFREQ >> 1;
            while (m >= 1 && j >= m) {
                j -= m;
                m >>= 1;
            }
            j += m;
        }
        return bitrevtable;
    }
    initCosSinTable(NFREQ) {
        const cossintable = [];
        let dftsize = 2;
        while (dftsize <= NFREQ) {
            const theta = (-2.0 * Math.PI) / dftsize;
            cossintable.push(new Float32Array([Math.cos(theta), Math.sin(theta)]));
            dftsize <<= 1;
        }
        return cossintable;
    }
    timeToFrequencyDomain(inWavedata, outSpectraldata) {
        if (!this.temp1 || !this.temp2 || !this.cossintable)
            return;
        // Converts time-domain samples from inWavedata[]
        //   into frequency-domain samples in outSpectraldata[].
        // The array lengths are the two parameters to Init().
        // The last sample of the output data will represent the frequency
        //   that is 1/4th of the input sampling rate.  For example,
        //   if the input wave data is sampled at 44,100 Hz, then the last
        //   sample of the spectral data output will represent the frequency
        //   11,025 Hz.  The first sample will be 0 Hz; the frequencies of
        //   the rest of the samples vary linearly in between.
        // Note that since human hearing is limited to the range 200 - 20,000
        //   Hz.  200 is a low bass hum; 20,000 is an ear-piercing high shriek.
        // Each time the frequency doubles, that sounds like going up an octave.
        //   That means that the difference between 200 and 300 Hz is FAR more
        //   than the difference between 5000 and 5100, for example!
        // So, when trying to analyze bass, you'll want to look at (probably)
        //   the 200-800 Hz range; whereas for treble, you'll want the 1,400 -
        //   11,025 Hz range.
        // If you want to get 3 bands, try it this way:
        //   a) 11,025 / 200 = 55.125
        //   b) to get the number of octaves between 200 and 11,025 Hz, solve for n:
        //          2^n = 55.125
        //          n = log 55.125 / log 2
        //          n = 5.785
        //   c) so each band should represent 5.785/3 = 1.928 octaves; the ranges are:
        //          1) 200 - 200*2^1.928                    or  200  - 761   Hz
        //          2) 200*2^1.928 - 200*2^(1.928*2)        or  761  - 2897  Hz
        //          3) 200*2^(1.928*2) - 200*2^(1.928*3)    or  2897 - 11025 Hz
        // A simple sine-wave-based envelope is convolved with the waveform
        //   data before doing the FFT, to emeliorate the bad frequency response
        //   of a square (i.e. nonexistent) filter.
        // You might want to slightly damp (blur) the input if your signal isn't
        //   of a very high quality, to reduce high-frequency noise that would
        //   otherwise show up in the output.
        // code should be smart enough to call Init before this function
        //if (!bitrevtable) return;
        //if (!temp1) return;
        //if (!temp2) return;
        //if (!cossintable) return;
        // 1. set up input to the fft
        for (let i = 0; i < this.temp1.length; i++) {
            const idx = this.bitrevtable[i];
            if (idx < inWavedata.length) {
                this.temp1[i] =
                    inWavedata[idx] * (this.envelope ? this.envelope[idx] : 1);
            }
            else {
                this.temp1[i] = 0;
            }
        }
        this.temp2.fill(0);
        // 2. Perform FFT
        const real = this.temp1;
        const imag = this.temp2;
        let dftsize = 2;
        let t = 0;
        while (dftsize <= this.temp1.length) {
            const wpr = this.cossintable[t][0];
            const wpi = this.cossintable[t][1];
            let wr = 1.0;
            let wi = 0.0;
            const hdftsize = dftsize >> 1;
            for (let m = 0; m < hdftsize; m += 1) {
                for (let i = m; i < this.temp1.length; i += dftsize) {
                    const j = i + hdftsize;
                    const tempr = wr * real[j] - wi * imag[j];
                    const tempi = wr * imag[j] + wi * real[j];
                    real[j] = real[i] - tempr;
                    imag[j] = imag[i] - tempi;
                    real[i] += tempr;
                    imag[i] += tempi;
                }
                const wtemp = wr;
                wr = wr * wpr - wi * wpi;
                wi = wi * wpr + wtemp * wpi;
            }
            dftsize <<= 1;
            ++t;
        }
        // 3. take the magnitude & equalize it (on a log10 scale) for output
        for (let i = 0; i < outSpectraldata.length; i++) {
            outSpectraldata[i] =
                Math.sqrt(real[i] * real[i] + imag[i] * imag[i]) *
                    (this.equalize ? this.equalize[i] : 1);
        }
    }
}
/**
 * Base class of Visualizer (animation frame renderer engine)
 */
class VisPaintHandler {
    _vis;
    _ctx;
    constructor(vis) {
        this._vis = vis;
        this._ctx = vis.canvas.getContext("2d");
    }
    /**
     * Attempt to build cached bitmaps for later use while rendering a frame.
     * Purpose: fast rendering in animation loop
     */
    prepare() { }
    /**
     * Called once per frame rendering
     */
    paintFrame() { }
    /**
     * Attempt to cleanup cached bitmaps
     */
    dispose() { }
}
/**
 * Feeds audio data to the FFT.
 * @param analyser The AnalyserNode used to get the audio data.
 * @param fft The FFTNullsoft instance from the PaintHandler.
 */
function processFFT(analyser, fft, inWaveData, outSpectralData) {
    const dataArray = new Uint8Array(1024);
    analyser.getByteTimeDomainData(dataArray);
    for (let i = 0; i < dataArray.length; i++) {
        inWaveData[i] = (dataArray[i] - 128) / 24;
    }
    fft.timeToFrequencyDomain(inWaveData, outSpectralData);
}
class BarPaintHandler extends VisPaintHandler {
    saPeaks;
    saData2;
    saData;
    saFalloff;
    sample;
    barPeak;
    falloff;
    peakFalloff;
    pushDown;
    inWaveData = new Float32Array(1024);
    outSpectralData = new Float32Array(512);
    _analyser;
    _fft;
    _color = "rgb(255,255,255)";
    _colorPeak = "rgb(255,255,255)";
    // Off-screen canvas for pre-rendering a single bar gradient
    _bar = document.createElement("canvas");
    _peak = document.createElement("canvas");
    _16h = document.createElement("canvas"); // non-stretched
    _bufferLength;
    _dataArray;
    colorssmall;
    colorssmall2;
    _renderHeight;
    _smallVis;
    _pixelDensity;
    _doubled;
    _isMWOpen;
    paintBar;
    paintFrame;
    constructor(vis) {
        super(vis);
        this._analyser = this._vis.analyser;
        this._fft = new FFT();
        this._bufferLength = this._analyser.frequencyBinCount;
        this._dataArray = new Uint8Array(this._bufferLength);
        this._renderHeight = vis.renderHeight;
        this._smallVis = vis.smallVis;
        this._pixelDensity = vis.pixelDensity;
        this._doubled = vis.doubled;
        this._isMWOpen = vis.isMWOpen;
        this.colorssmall = [
            vis.colors[17],
            vis.colors[14],
            vis.colors[11],
            vis.colors[8],
            vis.colors[4],
        ];
        this.colorssmall2 = [
            vis.colors[17],
            vis.colors[16],
            vis.colors[14],
            vis.colors[13],
            vis.colors[11],
            vis.colors[10],
            vis.colors[8],
            vis.colors[7],
            vis.colors[5],
            vis.colors[4],
        ];
        this._16h.width = 1;
        this._16h.height = 16;
        this._16h.setAttribute("width", "75");
        this._16h.setAttribute("height", "16");
        // draws the analyzer and handles changing the bandwidth correctly
        this.paintFrame = this.paintAnalyzer.bind(this);
        this.saPeaks = new Int16Array(76).fill(0);
        this.saData2 = new Float32Array(76).fill(0);
        this.saData = new Int16Array(76).fill(0);
        this.saFalloff = new Float32Array(76).fill(0);
        this.sample = new Float32Array(76).fill(0);
        this.barPeak = new Int16Array(76).fill(0); // Needs to be specified as Int16 else the peaks don't behave as they should
        this.pushDown = 0;
        switch (this._vis.coloring) {
            case "fire":
                this.paintBar = this.paintBarFire.bind(this);
                break;
            case "line":
                this.paintBar = this.paintBarLine.bind(this);
                break;
            default:
                this.paintBar = this.paintBarNormal.bind(this);
                break;
        }
        switch (this._vis.saFalloff) {
            case "slower":
                this.falloff = 3;
                break;
            case "slow":
                this.falloff = 6;
                break;
            case "moderate":
                this.falloff = 12;
                break;
            case "fast":
                this.falloff = 16;
                break;
            case "faster":
                this.falloff = 32;
                break;
            default:
                this.falloff = 12;
                break;
        }
        switch (this._vis.saPeakFalloff) {
            case "slower":
                this.peakFalloff = 1.05;
                break;
            case "slow":
                this.peakFalloff = 1.1;
                break;
            case "moderate":
                this.peakFalloff = 1.2;
                break;
            case "fast":
                this.peakFalloff = 1.4;
                break;
            case "faster":
                this.peakFalloff = 1.6;
                break;
            default:
                this.peakFalloff = 1.1;
                break;
        }
    }
    prepare() {
        const vis = this._vis;
        //? paint peak
        this._peak.height = 1;
        this._peak.width = 1;
        let ctx = this._peak.getContext("2d");
        ctx.fillStyle = vis.colors[23];
        ctx.fillRect(0, 0, 1, 1);
        if (this._vis.smallVis) {
            this.pushDown = 0;
        }
        else if (this._vis.doubled && !this._vis.isMWOpen) {
            this.pushDown = 2;
        }
        else if (this._vis.doubled) {
            this.pushDown = 0;
        }
        else {
            this.pushDown = 2;
        }
        //? paint bar
        this._bar.height = 16;
        this._bar.width = 1;
        this._bar.setAttribute("width", "1");
        this._bar.setAttribute("height", "16");
        ctx = this._bar.getContext("2d");
        for (let y = 0; y < 16; y++) {
            if (this._vis.pixelDensity === 2 && this._vis.smallVis) {
                ctx.fillStyle = this.colorssmall2[-y + 9];
            }
            else {
                ctx.fillStyle = this._vis.smallVis
                    ? this.colorssmall[-y + 4]
                    : vis.colors[2 - this.pushDown - -y];
            }
            ctx.fillRect(0, y, 1, y + 1);
        }
    }
    /**
     * ⬜⬜⬜ ⬜⬜⬜
     * 🟧🟧🟧
     * 🟫🟫🟫 🟧🟧🟧
     * 🟫🟫🟫 🟫🟫🟫
     * 🟫🟫🟫 🟫🟫🟫 ⬜⬜⬜
     * 🟫🟫🟫 🟫🟫🟫 🟧🟧🟧
     * 🟫🟫🟫 🟫🟫🟫 🟫🟫🟫
     * 1 bar = multiple pixels
     */
    /**
     * ⬜⬜
     * 🟧
     * 🟫🟧
     * 🟫🟫⬜⬜
     * 🟫🟫🟧
     * 🟫🟫🟫🟧⬜
     * 🟫🟫🟫🟫🟧
     * drawing 1pixel width bars
     */
    paintAnalyzer() {
        if (!this._ctx)
            return;
        const ctx = this._ctx;
        ctx.fillStyle = this._color;
        let targetSize;
        let maxHeight;
        let maxWidth;
        if (this._vis.pixelDensity === 2) {
            targetSize = 75;
            maxHeight = 10;
        }
        else {
            targetSize = this._vis.smallVis ? 40 : 75;
            maxHeight = this._vis.smallVis ? 5 : 15;
        }
        processFFT(this._analyser, this._fft, this.inWaveData, this.outSpectralData);
        if (this._vis.smallVis) {
            if (this._vis.pixelDensity === 2) {
                maxWidth = 75; // this is not 37*2, but if this was 74, we'd be missing a pixel
                // someone here at Nullsoft screwed up...? or thought 74 didn't look good, I don't know.
            }
            else {
                maxWidth = 37;
            }
        }
        else {
            maxWidth = 75;
        }
        // RetroRadio: use the peak of each logarithmic band so narrow
        // harmonics are preserved even between the original sampling points.
        const wide = this._vis.bandwidth === "wide";
        const bandWidth = wide ? 4 : 1;
        const binCount = this.outSpectralData.length;
        const noiseFloor = 0.55;
        for (let start = 0; start < targetSize; start += bandWidth) {
            const end = Math.min(start + bandWidth, targetSize);
            const firstBin = Math.floor(binCount ** (start / targetSize));
            const endBin = Math.max(firstBin + 1, Math.floor(binCount ** (end / targetSize)));
            let peak = 0;
            for (let bin = firstBin; bin < endBin; bin++) {
                peak = Math.max(peak, this.outSpectralData[bin]);
            }
            const height = Math.max(0, Math.min(maxHeight, 3 * Math.log2(peak / noiseFloor)));
            this.sample.fill(height, start, end);
        }
        for (let x = 0; x < maxWidth; x++) {
            this.saData[x] = this.sample[x];
            // prevents saPeaks going out of bounds when switching to windowShade mode
            if (this.saPeaks[x] >= maxHeight * 256) {
                this.saPeaks[x] = maxHeight * 256;
            }
            this.saFalloff[x] -= this.falloff / 16.0;
            // Possible bar fall off values are
            // 3, 6, 12, 16, 32
            // Should there ever be some form of config options,
            // these should be used
            // 12 is the default of a fresh new Winamp installation
            if (this.saFalloff[x] <= this.saData[x]) {
                this.saFalloff[x] = this.saData[x];
            }
            if (this.saPeaks[x] <= Math.round(this.saFalloff[x] * 256)) {
                this.saPeaks[x] = this.saFalloff[x] * 256;
                this.saData2[x] = 3.0;
            }
            this.barPeak[x] = this.saPeaks[x] / 256;
            this.saPeaks[x] -= Math.round(this.saData2[x]);
            this.saData2[x] *= this.peakFalloff;
            // Possible peak fall off values are
            // 1.05f, 1.1f, 1.2f, 1.4f, 1.6f
            // 1.1f is the default of a fresh new Winamp installation
            if (this.saPeaks[x] <= 0) {
                this.saPeaks[x] = 0;
            }
            if (this._vis.smallVis) {
                // SORRY NOTHING
                // ironically enough the peaks do appear at the bottom here
            }
            else if (Math.round(this.barPeak[x]) < 1) {
                this.barPeak[x] = -3; // Push peaks outside the viewable area, this isn't a Modern Skin!
            }
            if (!wide || x % bandWidth !== bandWidth - 1) {
                this.paintBar(ctx, x, x, Math.round(this.saFalloff[x]) - this.pushDown, this.barPeak[x] + 1 - this.pushDown);
            }
        }
    }
    /**
     * 🟥
     * 🟧🟧
     * 🟨🟨🟨
     * 🟩🟩🟩🟩
     */
    paintBarNormal(ctx, x, x2, barHeight, peakHeight) {
        const h = ctx.canvas.height;
        const y = h - barHeight;
        ctx.drawImage(this._bar, 0, y, 1, h - y, x, y, x2 - x + 1, h - y);
        if (this._vis.peaks) {
            const peakY = h - peakHeight;
            ctx.drawImage(this._peak, 0, 0, 1, 1, x, peakY, x2 - x + 1, 1);
        }
    }
    /**
     * 🟥
     * 🟧🟥
     * 🟨🟧🟥
     * 🟩🟨🟧🟥
     */
    paintBarFire(ctx, x, x2, barHeight, peakHeight) {
        const h = ctx.canvas.height;
        const y = h - barHeight;
        ctx.drawImage(this._bar, 0, 0, this._bar.width, h - y, x, y, x2 - x + 1, h - y);
        if (this._vis.peaks) {
            const peakY = h - peakHeight;
            ctx.drawImage(this._peak, 0, 0, 1, 1, x, peakY, x2 - x + 1, 1);
        }
    }
    /**
     * 🟥
     * 🟥🟧
     * 🟥🟧🟨
     * 🟥🟧🟨🟩
     */
    paintBarLine(ctx, x, x2, barHeight, peakHeight) {
        const h = ctx.canvas.height;
        const y = h - barHeight;
        // FIXME: Line drawing is currently Fire mode!
        ctx.drawImage(this._bar, 0, // sx
        0, // sy
        this._bar.width, // sw
        h - y, // sh
        x, y, //  dx,dy
        x2 - x + 1, //dw
        h - y //dh
        );
        if (this._vis.peaks) {
            const peakY = h - peakHeight;
            ctx.drawImage(this._peak, 0, 0, 1, 1, x, peakY, x2 - x + 1, 1);
        }
    }
}
function slice1st(dataArray, sliceWidth, sliceNumber) {
    const start = sliceWidth * sliceNumber;
    return dataArray[start];
}
class WavePaintHandler extends VisPaintHandler {
    pushDown;
    _analyser;
    _bufferLength;
    _lastX = 0;
    _lastY = 0;
    _dataArray;
    _pixelRatio; // 1 or 2
    // Off-screen canvas for drawing perfect pixel (no blurred lines)
    _bar = document.createElement("canvas");
    _16h = document.createElement("canvas"); // non-stretched
    paintWav;
    constructor(vis) {
        super(vis);
        this._analyser = this._vis.analyser;
        this._bufferLength = this._analyser.fftSize;
        this._dataArray = new Uint8Array(this._bufferLength);
        this._16h.width = 1;
        this._16h.height = 16;
        this._16h.setAttribute("width", "75");
        this._16h.setAttribute("height", "16");
        //* see https://developer.mozilla.org/en-US/docs/Web/API/Window/devicePixelRatio#monitoring_screen_resolution_or_zoom_level_changes
        this._pixelRatio = window.devicePixelRatio || 1;
        // draws the oscilloscope and handles overly complex operations
        // in relation to oscilloscope style and main window states
        this.paintWav = this.paintOscilloscope.bind(this);
        this.pushDown = 0;
    }
    prepare() {
        const vis = this._vis;
        //? paint bar
        this._bar.width = 1;
        this._bar.height = 5;
        this._bar.setAttribute("width", "1");
        this._bar.setAttribute("height", "5");
        const ctx = this._bar.getContext("2d");
        if (ctx) {
            for (let y = 0; y < 5; y++) {
                ctx.fillStyle = vis.colors[18 + y];
                ctx.fillRect(0, y, 1, y + 1);
            }
        }
        // @ts-ignore
        this._ctx.imageSmoothingEnabled = false;
        // @ts-ignore
        this._ctx.mozImageSmoothingEnabled = false;
        // @ts-ignore
        this._ctx.webkitImageSmoothingEnabled = false;
        // @ts-ignore
        this._ctx.msImageSmoothingEnabled = false;
    }
    paintFrame() {
        if (!this._ctx)
            return;
        this._analyser.getByteTimeDomainData(this._dataArray);
        this._dataArray = this._dataArray.slice(0, 576);
        const bandwidth = this._dataArray.length;
        const _width = this._ctx.canvas.width;
        const _height = this._ctx.canvas.height;
        // width would technically be correct, but if the main window is
        // in windowshade mode, it is set to 150, making sliceWidth look
        // wrong in that mode, concerning the oscilloscope
        const sliceWidth = Math.floor(bandwidth / 75);
        // Iterate over the width of the canvas in fixed 75 pixels.
        for (let j = 0; j <= 75; j++) {
            const amplitude = slice1st(this._dataArray, sliceWidth, j);
            this.paintWav(j, amplitude);
        }
    }
    /**
     *
     * @param y 0..5
     * @returns value in use for coloring stuff in
     */
    colorIndex(y) {
        if (this._vis.smallVis) {
            return 0;
        }
        if (y >= 14)
            return 4;
        if (y >= 12)
            return 3;
        if (y >= 10)
            return 2;
        if (y >= 8)
            return 1;
        if (y >= 6)
            return 0;
        if (y >= 4)
            return 1;
        if (y >= 2)
            return 2;
        if (y >= 0)
            return 3;
        return 3;
    }
    paintOscilloscope(x, y) {
        // we skip rendering of the oscilloscope if we are in windowShade mode
        // previously the renderWidth variable in Vis.tsx scaled down the width
        // of the canvas, but i didn't really like the idea since we squished
        // down the result of y to fit within 35/75 pixels, winamp doesn't
        // squish it's audio data down in the x axis, resulting in only
        // getting a small portion of what we hear, they did it, so do we
        if (this._vis.smallVis && this._vis.doubled) {
            if (x >= 75) {
                // SORRY NOTHING
                return;
            }
        }
        else if (x >= (this._vis.smallVis ? 38 : 75)) {
            // SORRY NOTHING
            return;
        }
        // pushes vis down if not double size, winamp does this
        if (this._vis.smallVis) {
            this.pushDown = 0;
        }
        else if (this._vis.doubled && !this._vis.isMWOpen) {
            this.pushDown = 2;
        }
        else if (this._vis.doubled) {
            this.pushDown = 0;
        }
        else {
            this.pushDown = 2;
        }
        // rounds y down to the nearest int
        // before that even happens, y is scaled down and then doubled again (could've done * 8
        // but i feel this makes more sense to me)
        // y is then adjusted downward to be in the center of the scope
        y = Math.round((y / 16) * 2) - 9;
        // adjusts the center point of y if we are in windowShade mode, and if pixelDensity is 2
        // where it's adjusted further to give you the fullest view possible in that small window
        // else we leave y as is
        let yadjust;
        if (this._vis.pixelDensity === 2)
            yadjust = 3;
        else
            yadjust = 5;
        y = this._vis.smallVis ? y - yadjust : y;
        // scales down the already scaled down result of y to 0..10 or 0..5, depending on
        // if pixelDensity returns 2, this serves the purpose of avoiding full sending
        // y to that really tiny space we have there
        if (this._vis.smallVis && this._vis.pixelDensity === 2) {
            y = Math.round(((y + 11) / 16) * 10) - 5;
        }
        else if (this._vis.smallVis) {
            y = Math.round(((y + 11) / 16) * 5) - 2;
        }
        // clamp y to be within a certain range, here it would be 0..10 if both windowShade and pixelDensity apply
        // else we clamp y to 0..15 or 0..3, depending on renderHeight
        if (this._vis.smallVis && this._vis.pixelDensity === 2) {
            y = Math.max(0, Math.min(10 - 1, y));
        }
        else {
            y = Math.max(0, Math.min(this._vis.renderHeight - 1, y));
        }
        const v = y;
        if (x === 0)
            this._lastY = y;
        let top = y;
        let bottom = this._lastY;
        this._lastY = y;
        if (this._vis.oscStyle === "solid") {
            if (this._vis.pixelDensity === 2) {
                if (y >= (this._vis.smallVis ? 5 : 8)) {
                    top = this._vis.smallVis ? 5 : 8;
                    bottom = y;
                }
                else {
                    top = y;
                    bottom = this._vis.smallVis ? 5 : 7;
                }
                if (x === 0 && this._vis.smallVis) {
                    // why? i dont know!!
                    top = y;
                    bottom = y;
                }
            }
            else {
                if (y >= (this._vis.smallVis ? 2 : 8)) {
                    top = this._vis.smallVis ? 2 : 8;
                    bottom = y;
                }
                else {
                    top = y;
                    bottom = this._vis.smallVis ? 2 : 7;
                }
                if (x === 0 && this._vis.smallVis) {
                    // why? i dont know!!
                    top = y;
                    bottom = y;
                }
            }
        }
        else if (this._vis.oscStyle === "dots") {
            top = y;
            bottom = y;
        }
        else if (bottom < top) {
            [bottom, top] = [top, bottom];
            if (this._vis.smallVis) {
                // SORRY NOTHING
                // really just removes the smoother line descending thing that's present in the Main Window
            }
            else {
                top++; //top++, that emulates Winamp's/WACUP's OSC behavior correctly
            }
        }
        for (y = top; y <= bottom; y++) {
            this._ctx.drawImage(this._bar, 0, this.colorIndex(v), // sx,sy
            1, 1, // sw,sh
            x, y + this.pushDown, 1, 1 //dw,dh
            );
        }
    }
}
class NoVisualizerHandler extends VisPaintHandler {
    cleared = false;
    prepare() {
        this.cleared = false;
    }
    paintFrame() {
        if (!this._ctx)
            return;
        const _ctx = this._ctx;
        this.cleared = true;
    }
}

return {BarPaintHandler,WavePaintHandler,FFT};
})();
