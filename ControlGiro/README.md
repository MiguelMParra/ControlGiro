# ControlGiro — protótipo de diagnóstico

Projeto Android nativo em Java para testar o acelerômetro do Moto E7 Plus.

## O que mede
- aceleração bruta X/Y/Z;
- gravidade estimada por filtro passa-baixa;
- aceleração linear estimada (bruta menos gravidade estimada);
- frequência aproximada das amostras;
- inclinação (pitch/roll) estimada a partir da gravidade;
- componente parcial da velocidade angular inferida pela mudança do vetor gravidade.

## Limitação fundamental
Este aplicativo NÃO cria um giroscópio verdadeiro. Com apenas acelerômetro, não é possível observar rotação em torno do vetor da gravidade (yaw), nem separar perfeitamente gravidade e aceleração translacional durante movimentos rápidos. O valor angular exibido é apenas uma estimativa parcial para diagnóstico, não deve ser tratado como leitura real de giroscópio nem enviado ao StormVR sem validação.

## Como abrir
Abra a pasta `ControlGiro` no Android Studio. O projeto usa Android Gradle Plugin 8.7.3, compile SDK 35 e Java.

No aparelho, deixe-o parado alguns segundos, toque em **Calibrar posição atual** e depois teste movimentos lentos, rápidos e as duas posições de uso. A tela deve permanecer aberta durante a coleta nesta primeira versão.
