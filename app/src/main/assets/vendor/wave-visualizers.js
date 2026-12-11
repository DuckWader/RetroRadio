// Wave.js renderers, commit 7ed12c4fc32c3174e08e7622e34c47282919a888. See WAVE-LICENSE.txt.
const WaveVisualizers = (() => {
class AudioData {
    data;
    constructor(audioBufferData) {
        this.data = audioBufferData;
    }
    setFrequencyBand(band) {
        let baseLength = Math.floor(this.data.length * .0625);
        let lowsLength = Math.floor(this.data.length * .0625);
        let midsLength = Math.floor(this.data.length * .375);
        ;
        let bands = {
            base: this.data.slice(0, baseLength),
            lows: this.data.slice(baseLength + 1, baseLength + lowsLength),
            mids: this.data.slice(baseLength + lowsLength + 1, baseLength + lowsLength + midsLength),
            highs: this.data.slice(baseLength + lowsLength + midsLength + 1)
        };
        this.data = bands[band];
    }
    scaleData(maxSize) {
        if (!(maxSize < 255))
            return;
        this.data = this.data.map(value => {
            let percent = Math.round((value / 255) * 100) / 100;
            return maxSize * percent;
        });
    }
}

class Shapes {
    _canvasContext;
    constructor(canvasContext) {
        this._canvasContext = canvasContext;
    }
    toRadians(degrees) {
        return (degrees * Math.PI) / 180;
    }
    toDegrees(radians) {
        return (radians * 180) / Math.PI;
    }
    _rotatePoint(originX, originY, pointX, pointY, degrees) {
        let angle = this.toRadians(degrees);
        let x = Math.cos(angle) * (pointX - originX) - Math.sin(angle) * (pointY - originY) + originX;
        let y = Math.sin(angle) * (pointX - originX) + Math.cos(angle) * (pointY - originY) + originY;
        return { x, y };
    }
    _makeGradient(colors, rotate) {
        let startX = 0;
        let startY = this._canvasContext.canvas.height / 2;
        let endX = this._canvasContext.canvas.width;
        let endY = this._canvasContext.canvas.height / 2;
        if (rotate) {
            let originX = this._canvasContext.canvas.width / 2;
            let originY = this._canvasContext.canvas.height / 2;
            let rotatedStart = this._rotatePoint(originX, originY, startX, startY, rotate);
            startX = rotatedStart.x;
            startY = rotatedStart.y;
            let rotatedEnd = this._rotatePoint(originX, originY, endX, endY, rotate);
            endX = rotatedEnd.x;
            endY = rotatedEnd.y;
        }
        let gradient = this._canvasContext.createLinearGradient(startX, startY, endX, endY);
        colors.forEach((color, i) => {
            gradient.addColorStop((1 / colors.length) * i, color);
        });
        return gradient;
    }
    async _makeImage(srcUrl) {
        let img = new Image();
        img.src = srcUrl;
        return new Promise((res, rej) => {
            img.onload = () => {
                let pattern = this._canvasContext.createPattern(img, "repeat");
                res(pattern);
            };
        });
    }
    _implementOptions(options, closePath = true) {
        if (typeof options?.lineColor == "string")
            this._canvasContext.strokeStyle = options.lineColor;
        else if (options?.lineColor?.gradient)
            this._canvasContext.strokeStyle = this._makeGradient(options.lineColor.gradient, options.lineColor.rotate);
        else if (options?.lineColor?.image)
            this._makeImage(options?.lineColor?.image).then(img => this._canvasContext.strokeStyle = img);
        else
            this._canvasContext.strokeStyle = "#000";
        if (typeof options?.fillColor == "string")
            this._canvasContext.fillStyle = options.fillColor;
        else if (options?.fillColor?.gradient)
            this._canvasContext.fillStyle = this._makeGradient(options.fillColor.gradient, options.fillColor.rotate);
        else if (options?.fillColor?.image)
            this._makeImage(options?.fillColor?.image).then(img => this._canvasContext.fillStyle = img);
        else
            this._canvasContext.fillStyle = "#000";
        this._canvasContext.lineCap = (options?.rounded ? "round" : "butt") ?? "butt";
        this._canvasContext.lineWidth = options?.lineWidth ?? 1.0;
        this._canvasContext.shadowColor = options?.glow?.color ?? "rgba(0,0,0,0)";
        this._canvasContext.shadowBlur = options?.glow?.strength ?? 0;
        this._canvasContext.shadowOffsetX = 0;
        this._canvasContext.shadowOffsetY = 0;
        if (closePath)
            this._canvasContext.closePath();
        this._canvasContext.stroke();
        if (closePath)
            this._canvasContext.fill();
    }
    arc(x, y, diameter, startAngleInDegrees, endAngleInDegrees, options) {
        this._canvasContext.beginPath();
        this._canvasContext.arc(x, y, diameter / 2, this.toRadians(startAngleInDegrees), this.toRadians(endAngleInDegrees));
        this._implementOptions(options, false);
        return this;
    }
    circle(x, y, diameter, options) {
        this._canvasContext.beginPath();
        this._canvasContext.arc(x, y, diameter / 2, 0, 2 * Math.PI);
        this._implementOptions(options);
        return this;
    }
    line(fromX, fromY, toX, toY, options) {
        this._canvasContext.beginPath();
        this._canvasContext.moveTo(fromX, fromY);
        this._canvasContext.lineTo(toX, toY);
        this._implementOptions(options);
        return this;
    }
    polygon(points, options) {
        this._canvasContext.beginPath();
        this._canvasContext.moveTo(points[0].x, points[0].y);
        for (let i = 0; i < points.length; i++) {
            let point = points[i];
            let nextPoint = points[i + 1] ?? point;
            let xc = (point.x + nextPoint.x) / 2;
            let yc = (point.y + nextPoint.y) / 2;
            if (options?.rounded)
                this._canvasContext.quadraticCurveTo(points[i].x, points[i].y, xc, yc);
            else
                this._canvasContext.lineTo(points[i].x, points[i].y);
        }
        this._implementOptions(options);
        return this;
    }
    rectangle(x, y, width, height, options) {
        let radius = options?.radius ?? 0;
        if (width < 2 * radius)
            radius = width / 2;
        if (height < 2 * radius)
            radius = height / 2;
        this._canvasContext.beginPath();
        this._canvasContext.moveTo(x + radius, y);
        this._canvasContext.arcTo(x + width, y, x + width, y + height, radius);
        this._canvasContext.arcTo(x + width, y + height, x, y + height, radius);
        this._canvasContext.arcTo(x, y + height, x, y, radius);
        this._canvasContext.arcTo(x, y, x + width, y, radius);
        this._implementOptions(options);
        return this;
    }
}

/**
 * These are the options for the Circles animation [[ICirclesOptions]]
 */
class Circles {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        const centerX = width / 2;
        const centerY = height / 2;
        this._options = {
            count: 40,
            diameter: 0,
            fillColor: "rgba(0,0,0,0)",
            frequencyBand: "mids",
            ...this._options
        };
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        for (let i = 0; i < this._options.count; i++) {
            let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
            let dataValue = audioData.data[dataIndex];
            shapes.circle(centerX, centerY, this._options.diameter + dataValue, this._options);
        }
    }
}

/**
 * These are the options for the Cubes animation [[ICubesOptions]]
 */
class Cubes {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        this._options = {
            count: 20,
            frequencyBand: "mids",
            gap: 5,
            ...this._options
        };
        const cubeWidth = Math.floor((width - (this._options.gap * this._options.count)) / this._options.count);
        if (!this._options?.cubeHeight)
            this._options.cubeHeight = cubeWidth;
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        if (this._options?.mirroredX) {
            let n = 1;
            for (let i = Math.ceil(audioData.data.length / 2); i < audioData.data.length; i++) {
                audioData.data[i] = audioData.data[Math.ceil(audioData.data.length / 2) - n];
                n++;
            }
        }
        if (this._options?.top) {
            for (let i = 0; i < this._options.count; i++) {
                let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                let dataValue = audioData.data[dataIndex];
                let x = (this._options.gap + cubeWidth) * i;
                let cubeCount = Math.ceil(dataValue / cubeWidth);
                for (let j = 0; j < cubeCount; j++) {
                    let y = j * (this._options.cubeHeight + this._options.gap);
                    shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                }
            }
        }
        if (this._options?.right) {
            for (let i = 0; i < this._options.count; i++) {
                let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                let dataValue = audioData.data[dataIndex];
                let y = i * (this._options.cubeHeight + this._options.gap);
                let cubeCount = Math.ceil(dataValue / cubeWidth);
                for (let j = 0; j < cubeCount; j++) {
                    let x = width - ((this._options.gap + cubeWidth) * j);
                    shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                }
            }
        }
        if (this._options?.bottom || (!this._options?.top && !this._options?.right && !this._options?.left && !this._options?.center)) {
            for (let i = 0; i < this._options.count; i++) {
                let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                let dataValue = audioData.data[dataIndex];
                let x = (this._options.gap + cubeWidth) * i;
                let cubeCount = Math.ceil(dataValue / cubeWidth);
                for (let j = 0; j < cubeCount; j++) {
                    let y = height - (j * (this._options.cubeHeight + this._options.gap));
                    shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                }
            }
        }
        if (this._options?.left) {
            for (let i = 0; i < this._options.count; i++) {
                let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                let dataValue = audioData.data[dataIndex];
                let y = i * (this._options.cubeHeight + this._options.gap);
                let cubeCount = Math.ceil(dataValue / cubeWidth);
                for (let j = 0; j < cubeCount; j++) {
                    let x = ((this._options.gap + cubeWidth) * j);
                    shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                }
            }
        }
        if (this._options?.center) {
            for (let i = 0; i < this._options.count; i++) {
                let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                let dataValue = audioData.data[dataIndex];
                let x = (this._options.gap + cubeWidth) * i;
                let cubeCount = Math.ceil(dataValue / cubeWidth);
                for (let j = 0; j < cubeCount; j++) {
                    let y = (height / 2) - (j * (this._options.cubeHeight + this._options.gap));
                    shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                }
            }
            if (this._options?.mirroredY) {
                for (let i = 0; i < this._options.count; i++) {
                    let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
                    let dataValue = audioData.data[dataIndex];
                    let x = (this._options.gap + cubeWidth) * i;
                    let cubeCount = Math.ceil(dataValue / cubeWidth);
                    for (let j = 0; j < cubeCount; j++) {
                        let y = (height / 2) + (j * (this._options.cubeHeight + this._options.gap));
                        shapes.rectangle(x, y, cubeWidth, this._options.cubeHeight, this._options);
                    }
                }
            }
        }
    }
}

/**
 * These are the options for the Flower animation [[IFlowerOptions]]
 */
class Flower {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        this._options = {
            count: 20,
            diameter: height / 3,
            frequencyBand: "mids",
            rotate: 0,
            ...this._options
        };
        let centerX = width / 2;
        let centerY = height / 2;
        let degrees = (360 / this._options.count);
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        for (let i = 0; i < this._options.count; i++) {
            let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
            let dataValue = audioData.data[dataIndex];
            let radians1 = shapes.toRadians((degrees * i) + this._options.rotate);
            let radians2 = shapes.toRadians((degrees * (i + 1)) + this._options.rotate);
            let point1X = (this._options.diameter / 2) * Math.cos(radians1) + centerX;
            let point1Y = (this._options.diameter / 2) * Math.sin(radians1) + centerY;
            let point2X = (this._options.diameter / 2) * Math.cos(radians2) + centerX;
            let point2Y = (this._options.diameter / 2) * Math.sin(radians2) + centerY;
            let diameter2 = this._options.diameter + dataValue;
            let point3X = (diameter2 / 2) * Math.cos(radians1) + centerX;
            let point3Y = (diameter2 / 2) * Math.sin(radians1) + centerY;
            let point4X = (diameter2 / 2) * Math.cos(radians2) + centerX;
            let point4Y = (diameter2 / 2) * Math.sin(radians2) + centerY;
            shapes.polygon([
                { x: point1X, y: point1Y },
                { x: point3X, y: point3Y },
                { x: point4X, y: point4Y },
                { x: point2X, y: point2Y },
            ], this._options);
        }
    }
}

/**
 * These are the options for the Glob animation [[IGlobOptions]]
 */
class Glob {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        const centerX = width / 2;
        const centerY = height / 2;
        this._options = {
            count: 100,
            diameter: height / 3,
            frequencyBand: "mids",
            rounded: true,
            ...this._options
        };
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        if (this._options?.mirroredX) {
            let n = 1;
            for (let i = Math.ceil(audioData.data.length / 2); i < audioData.data.length; i++) {
                audioData.data[i] = audioData.data[Math.ceil(audioData.data.length / 2) - n];
                n++;
            }
        }
        let points = [];
        for (let i = 0; i < this._options.count; i++) {
            let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
            let dataValue = audioData.data[dataIndex];
            let degrees = 360 / this._options.count;
            let newDiameter = this._options.diameter + dataValue;
            let x = centerX + (newDiameter / 2) * Math.cos(shapes.toRadians(degrees * i));
            let y = centerY + (newDiameter / 2) * Math.sin(shapes.toRadians(degrees * i));
            points.push({ x, y });
        }
        points.push(points[0]);
        shapes.polygon(points, this._options);
    }
}

/**
 * These are the options for the Shine animation [[IShineOptions]]
 */
class Shine {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        this._options = {
            count: 30,
            rotate: 0,
            diameter: height / 3,
            frequencyBand: "mids",
            ...this._options
        };
        let centerX = width / 2;
        let centerY = height / 2;
        let degrees = (360 / this._options.count);
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        for (let i = 0; i < this._options.count; i++) {
            let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
            let dataValue = audioData.data[dataIndex];
            let radians = shapes.toRadians((degrees * i) + this._options.rotate);
            let diameter = this._options?.offset ? this._options.diameter - (dataValue / 2) : this._options.diameter;
            let diameter2 = this._options.diameter + dataValue;
            let point1X = (diameter / 2) * Math.cos(radians) + centerX;
            let point1Y = (diameter / 2) * Math.sin(radians) + centerY;
            let point2X = (diameter2 / 2) * Math.cos(radians) + centerX;
            let point2Y = (diameter2 / 2) * Math.sin(radians) + centerY;
            shapes.line(point1X, point1Y, point2X, point2Y, this._options);
        }
    }
}

/**
 * These are the options for the Turntable animation [[ITurntableOptions]]
 */
class Turntable {
    _options;
    constructor(options) {
        this._options = options ?? {};
    }
    draw(audioBufferData, canvas) {
        const { height, width } = canvas.canvas;
        const shapes = new Shapes(canvas);
        const audioData = new AudioData(audioBufferData);
        this._options = {
            count: 20,
            rotate: 0,
            diameter: height / 3,
            cubeHeight: 20,
            frequencyBand: "mids",
            gap: 5,
            ...this._options
        };
        const centerX = width / 2;
        const centerY = height / 2;
        const degrees = (360 / this._options.count);
        if (this._options.frequencyBand)
            audioData.setFrequencyBand(this._options.frequencyBand);
        audioData.scaleData(Math.min(width, height));
        for (let i = 0; i < this._options.count; i++) {
            let dataIndex = Math.floor(audioData.data.length / this._options.count) * i;
            let dataValue = audioData.data[dataIndex];
            for (let j = 0; j < dataValue / this._options.cubeHeight; j++) {
                let diameter1 = this._options.diameter + (this._options.cubeHeight * j) + this._options.gap;
                let diameter2 = this._options.diameter + (this._options.cubeHeight * (j + 1));
                let radians1 = shapes.toRadians((degrees * i) + this._options.rotate + (this._options.gap / 4));
                let radians2 = shapes.toRadians((degrees * (i + 1)) + this._options.rotate);
                let point1X = (diameter1 / 2) * Math.cos(radians1) + centerX;
                let point1Y = (diameter1 / 2) * Math.sin(radians1) + centerY;
                let point2X = (diameter1 / 2) * Math.cos(radians2) + centerX;
                let point2Y = (diameter1 / 2) * Math.sin(radians2) + centerY;
                let point3X = (diameter2 / 2) * Math.cos(radians1) + centerX;
                let point3Y = (diameter2 / 2) * Math.sin(radians1) + centerY;
                let point4X = (diameter2 / 2) * Math.cos(radians2) + centerX;
                let point4Y = (diameter2 / 2) * Math.sin(radians2) + centerY;
                shapes.polygon([
                    { x: point1X, y: point1Y },
                    { x: point3X, y: point3Y },
                    { x: point4X, y: point4Y },
                    { x: point2X, y: point2Y },
                ], this._options);
            }
        }
    }
}
return {Circles,Cubes,Flower,Glob,Shine,Turntable};
})();
