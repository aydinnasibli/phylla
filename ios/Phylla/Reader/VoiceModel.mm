#import "VoiceModel.h"
#include <algorithm>
#include <memory>
#include <random>
#include <vector>
#include <onnxruntime/onnxruntime_cxx_api.h>

static const int RATE = 44100;
static const int STEPS = 8;
static const int CHANNELS = 144;
/// Samples in one step of the model's own time.
static const int LATENT = 3072;

static void flat(id x, std::vector<float> &out) {
    if ([x isKindOfClass:NSArray.class]) {
        for (id y in x) flat(y, out);
    } else {
        out.push_back([x floatValue]);
    }
}

@implementation VoiceModel {
    std::unique_ptr<Ort::Env> _env;
    std::unique_ptr<Ort::Session> _duration, _encoder, _estimator, _vocoder;
    std::vector<float> _style, _durationStyle;
    std::mt19937 _random;
}

- (nullable instancetype)initWithFolder:(NSString *)folder {
    if (!(self = [super init])) return nil;
    try {
        _env = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "phylla");
        Ort::SessionOptions options;
        // Two threads are faster than four (the phone's small cores hold the big ones up), and leave room for the page.
        options.SetIntraOpNumThreads(2);
        // Less memory and heat for hardly any speed.
        options.AddConfigEntry("session.intra_op.allow_spinning", "0");
        options.DisableCpuMemArena();
        options.DisableMemPattern();
        auto open = [&](NSString *name) {
            return std::make_unique<Ort::Session>(*_env, [folder stringByAppendingPathComponent:name].fileSystemRepresentation, options);
        };
        _duration = open(@"duration_predictor.onnx");
        _encoder = open(@"text_encoder.onnx");
        _estimator = open(@"vector_estimator.onnx");
        _vocoder = open(@"vocoder.onnx");
        NSData *json = [NSData dataWithContentsOfFile:[folder stringByAppendingPathComponent:@"M1.json"]];
        NSDictionary *style = json ? [NSJSONSerialization JSONObjectWithData:json options:0 error:nil] : nil;
        flat(style[@"style_ttl"][@"data"], _style);
        flat(style[@"style_dp"][@"data"], _durationStyle);
        if (_style.size() != 50 * 256 || _durationStyle.size() != 8 * 16) return nil;
        _random.seed(1);
        return self;
    } catch (const std::exception &) {
        return nil;
    }
}

- (nullable NSData *)sayIds:(NSData *)ids stopped:(BOOL (^NS_NOESCAPE)(void))stopped {
    try {
        std::vector<int64_t> text((const int64_t *)ids.bytes, (const int64_t *)ids.bytes + ids.length / sizeof(int64_t));
        const int64_t n = (int64_t)text.size();
        std::vector<float> textMask(n, 1.f);
        auto memory = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        // Tensors only point at these numbers, which outlive the runs.
        auto floats = [&](std::vector<float> &v, std::vector<int64_t> shape) {
            return Ort::Value::CreateTensor<float>(memory, v.data(), v.size(), shape.data(), shape.size());
        };
        auto textIds = [&] {
            const int64_t shape[] = {1, n};
            return Ort::Value::CreateTensor<int64_t>(memory, text.data(), text.size(), shape, 2);
        };
        auto run = [](Ort::Session &session, std::vector<const char *> names, std::vector<Ort::Value> &inputs, const char *output) {
            return std::move(session.Run(Ort::RunOptions{nullptr}, names.data(), inputs.data(), inputs.size(), &output, 1)[0]);
        };

        std::vector<Ort::Value> in;
        in.push_back(textIds());
        in.push_back(floats(_durationStyle, {1, 8, 16}));
        in.push_back(floats(textMask, {1, 1, n}));
        const float seconds = run(*_duration, {"text_ids", "style_dp", "text_mask"}, in, "duration").GetTensorData<float>()[0];

        in.clear();
        in.push_back(textIds());
        in.push_back(floats(_style, {1, 50, 256}));
        in.push_back(floats(textMask, {1, 1, n}));
        Ort::Value encoding = run(*_encoder, {"text_ids", "style_ttl", "text_mask"}, in, "text_emb");
        std::vector<float> encoded(encoding.GetTensorData<float>(), encoding.GetTensorData<float>() + 256 * n);

        const int64_t samples = (int64_t)(seconds * RATE);
        const int64_t length = (samples + LATENT - 1) / LATENT;
        std::vector<float> x(CHANNELS * length), latentMask(length, 1.f), step(1), steps(1, (float)STEPS);
        std::normal_distribution<float> noise;
        for (auto &v : x) v = noise(_random);
        for (int k = 0; k < STEPS; k++) {
            if (stopped()) return nil;
            step[0] = (float)k;
            in.clear();
            in.push_back(floats(x, {1, CHANNELS, length}));
            in.push_back(floats(encoded, {1, 256, n}));
            in.push_back(floats(_style, {1, 50, 256}));
            in.push_back(floats(latentMask, {1, 1, length}));
            in.push_back(floats(textMask, {1, 1, n}));
            in.push_back(floats(step, {1}));
            in.push_back(floats(steps, {1}));
            Ort::Value next = run(
                *_estimator, {"noisy_latent", "text_emb", "style_ttl", "latent_mask", "text_mask", "current_step", "total_step"}, in, "denoised_latent");
            std::copy_n(next.GetTensorData<float>(), x.size(), x.begin());
        }
        if (stopped()) return nil;
        in.clear();
        in.push_back(floats(x, {1, CHANNELS, length}));
        Ort::Value sound = run(*_vocoder, {"latent"}, in, "wav_tts");
        const size_t count = std::min((size_t)samples, sound.GetTensorTypeAndShapeInfo().GetElementCount());
        return [NSData dataWithBytes:sound.GetTensorData<float>() length:count * sizeof(float)];
    } catch (const std::exception &) {
        return nil;
    }
}

@end
